package de.tiregelwerk.sync.vorbereitung.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.RunStateStore
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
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
    private val runner: Runner = SystemRunner,
    private val preflight: Preflight = Preflight(runner),
    private val clock: () -> Instant = Instant::now,
) {
    class Result(
        val runId: String,
        val worktree: Path,
    )

    /** Wirft `IllegalArgumentException`; schlägt [Preflight] fehl, bleibt der Worktree ohne Laufstatus stehen. */
    fun run(
        root: Path,
        auftrag: String = "",
        session: Path? = null,
    ): Result {
        val main = root.toRealPath()
        git(main, "fetch", "--quiet", "origin", "main")
        requireCurrentTooling(main)
        val runId = runId()
        val worktree = createWorktree(main, runId)
        preflight.run(worktree, session)
        createState(worktree, runId, auftrag)
        return Result(runId, worktree)
    }

    private fun requireCurrentTooling(main: Path) {
        val differing =
            git(main, "diff", "--name-only", "origin/main", "--", *TOOLING) +
                git(main, "ls-files", "--others", "--exclude-standard", "--", *TOOLING)
        require(differing.isEmpty()) {
            "prepare: Werkzeug-Code im Haupt-Checkout $main weicht von origin/main ab (${differing.joinToString()}). " +
                "Abhilfe: git -C $main pull --ff-only, lokale Änderungen vorher sichern"
        }
    }

    private fun runId() = RUN_ID.format(clock())

    private fun createWorktree(
        main: Path,
        runId: String,
    ): Path {
        val worktree = main.resolveSibling("${main.fileName}-sync-$runId")
        git(main, "worktree", "add", "--quiet", "--detach", "$worktree", "origin/main")
        return worktree
    }

    private fun createState(
        worktree: Path,
        runId: String,
        auftrag: String,
    ) {
        RunStateStore(worktree, clock).update(runId, "triage", "running", auftrag = auftrag)
    }

    /** Ausgabezeilen von git; Exit ungleich 0 ist ein Fehler. */
    private fun git(
        dir: Path,
        vararg args: String,
    ): List<String> {
        val r = runner.run(dir, listOf("git") + args)
        require(r.exit == 0) { "prepare: git ${args.joinToString(" ")} in $dir fehlgeschlagen: ${r.err.trim()}" }
        return r.out.lines().filter { it.isNotBlank() }
    }

    private companion object {
        val RUN_ID: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)
        val TOOLING = arrayOf("tooling", "gradle", "build.gradle.kts", "settings.gradle.kts")
    }
}
