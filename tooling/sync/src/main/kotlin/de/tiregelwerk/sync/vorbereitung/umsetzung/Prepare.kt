package de.tiregelwerk.sync.vorbereitung.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.RunStateStore
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import de.tiregelwerk.sync.vorbereitung.pruefung.Git
import de.tiregelwerk.sync.vorbereitung.pruefung.Preflight
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * `prepare`: Beginn eines Pflege-Laufs. Erzeugt die Lauf-ID, legt den Worktree von `origin/main` neben dem
 * Haupt-Checkout an, ruft [Preflight] auf und legt danach den Laufstatus an. Läuft mit dem Code des Haupt-Checkouts,
 * deshalb muss dessen Werkzeug-Code `origin/main` entsprechen.
 */
class Prepare(
    runner: Runner = SystemRunner,
    private val preflight: Preflight = Preflight(runner),
    private val clock: () -> Instant = Instant::now,
) {
    private val git = Git(runner, "prepare")

    class Result(
        val runId: String,
        val worktree: Path,
    ) {
        /** Diese Zeilen übernimmt die Hauptsitzung (Playbook, `vorbereitung`). */
        fun lines() = "Lauf-ID: $runId\nWorktree: $worktree"
    }

    /** Wirft `IllegalArgumentException`; entsteht schon ein Worktree, nennt die Meldung ihn. */
    fun run(
        root: Path,
        auftrag: String = "",
        session: Path? = null,
    ): Result {
        val main = mainCheckout(root)
        RunStateStore.requireValidAuftrag(auftrag)
        fetch(main)
        requireCurrentTooling(main)
        val runId = runId()
        val worktree = createWorktree(main, runId)
        try {
            preflight.run(worktree, session)
            createState(worktree, runId, auftrag)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException(
                "${e.message}\nWorktree ohne Laufstatus: $worktree. Entfernen: git -C $main worktree remove $worktree",
                e,
            )
        }
        return Result(runId, worktree)
    }

    private fun mainCheckout(root: Path): Path {
        val dir = root.toRealPath()
        val main = git.mainCheckout(dir)
        require(dir == main) { "prepare: $dir ist nicht der Haupt-Checkout. Abhilfe: in $main starten" }
        return main
    }

    private fun fetch(main: Path) {
        val r = git.call(main, "fetch", "--quiet", "origin", "main")
        require(r.exit == 0) {
            "prepare: git fetch origin main in $main fehlgeschlagen: ${r.err.trim()}. " +
                "Abhilfe: Netz, Remote origin und Zugangsdaten prüfen"
        }
    }

    private fun requireCurrentTooling(main: Path) {
        val differing =
            lines(git.ok(main, "diff", "--name-only", "origin/main", "--", *TOOLING)) +
                lines(git.ok(main, "ls-files", "--others", "--exclude-standard", "--", *TOOLING))
        require(differing.isEmpty()) {
            "prepare: Werkzeug-Code im Haupt-Checkout $main weicht von origin/main ab (${differing.joinToString()}). " +
                "Abhilfe: git -C $main switch main, dann git -C $main pull --ff-only; lokale Änderungen vorher sichern"
        }
    }

    private fun lines(out: String) = out.lines().filter { it.isNotBlank() }

    private fun runId() = RUN_ID.format(clock())

    private fun createWorktree(
        main: Path,
        runId: String,
    ): Path {
        val worktree = main.resolveSibling("${main.fileName}-sync-$runId")
        git.ok(main, "worktree", "add", "--quiet", "--detach", "$worktree", "origin/main")
        return worktree
    }

    private fun createState(
        worktree: Path,
        runId: String,
        auftrag: String,
    ) {
        RunStateStore(worktree, clock).update(runId, "triage", "running", auftrag = auftrag)
    }

    private companion object {
        val RUN_ID: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)

        /** Alles, was den Build von `prepare` bestimmt. */
        val TOOLING =
            arrayOf(
                "tooling",
                "buildSrc",
                "gradle",
                "gradlew",
                "gradlew.bat",
                "gradle.properties",
                "build.gradle.kts",
                "settings.gradle.kts",
            )
    }
}
