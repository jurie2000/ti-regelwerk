package de.tiregelwerk.sync.vorbereitung.umsetzung

import de.tiregelwerk.sync.gemeinsam.pruefung.UNPRINTABLE
import de.tiregelwerk.sync.gemeinsam.pruefung.requireCheck
import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.texts
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunStateStore
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import de.tiregelwerk.sync.vorbereitung.pruefung.AUFTRAG
import de.tiregelwerk.sync.vorbereitung.pruefung.Preflight
import de.tiregelwerk.sync.vorbereitung.pruefung.auftrag
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * `prepare`: Beginn eines Pflege-Laufs. Erzeugt die Lauf-ID, legt den Worktree von `origin/main` neben dem
 * Haupt-Checkout an, ruft [Preflight] auf, übernimmt den Auftrag aus `klaeren` nach `runs/<id>/auftrag.yaml`, prüft ihn
 * gegen `data/` und legt danach den Laufstatus an. Läuft mit dem Code des Haupt-Checkouts, deshalb muss dessen
 * Werkzeug-Code `origin/main` entsprechen.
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

    /**
     * [auftragDatei] ist der fertige Auftrag aus `klaeren`; ohne sie gilt `spec` über alle Quellen. Wirft
     * `IllegalArgumentException`; entsteht schon ein Worktree, nennt die Meldung ihn.
     */
    fun run(
        root: Path,
        auftragDatei: Path? = null,
        session: Path? = null,
    ): Result {
        val main = git.requireMainCheckout(root)
        require(auftragDatei == null || Files.isRegularFile(auftragDatei)) { "prepare: Auftragsdatei $auftragDatei gibt es nicht" }
        fetch(main)
        requireCurrentTooling(main)
        val runId = runId()
        val worktree = createWorktree(main, runId)
        try {
            preflight.run(worktree, session)
            val auftrag = takeOver(worktree, runId, auftragDatei)
            createState(worktree, runId, auftrag)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException(
                "${e.message}\nWorktree ohne Laufstatus: $worktree. Entfernen: git -C $main worktree remove $worktree",
                e,
            )
        }
        return Result(runId, worktree)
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

    /** Legt `runs/<id>/auftrag.yaml` an, prüft sie gegen `data/` im Worktree und liefert die Kurzform für `state.json`. */
    private fun takeOver(
        worktree: Path,
        runId: String,
        auftragDatei: Path?,
    ): String {
        val dir = RunFiles.runDir(worktree, runId)
        Files.createDirectories(dir)
        val file = dir.resolve(AUFTRAG)
        if (auftragDatei ==
            null
        ) {
            Files.writeString(file, ALLE_QUELLEN)
        } else {
            Files.copy(auftragDatei, file, StandardCopyOption.REPLACE_EXISTING)
        }
        try {
            requireCheck(worktree, runId) { auftrag() }
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("prepare: $AUFTRAG ungültig\n${e.message}", e)
        }
        return summary(RunFiles.yaml.readTree(file.toFile()))
    }

    /** `<Modus> <Kennungen>` oder `<Modus> <Bereich>`, höchstens 500 Zeichen, für `state.json` und die Anzeige. */
    private fun summary(auftrag: com.fasterxml.jackson.databind.JsonNode): String {
        val rest = auftrag.texts("ids").ifEmpty { listOf(auftrag["area"].asText()) }
        return "${auftrag["mode"].asText()} ${rest.joinToString(" ")}".replace(UNPRINTABLE, " ").trim().take(MAX_AUFTRAG)
    }

    private fun createState(
        worktree: Path,
        runId: String,
        auftrag: String,
    ) {
        RunStateStore(worktree, clock).update(runId, "discover", "running", auftrag = auftrag)
    }

    private companion object {
        const val MAX_AUFTRAG = 500

        /** Ohne Auftragsdatei: alle Quellen auf neue Versionen prüfen. */
        const val ALLE_QUELLEN = "mode: spec\narea: Alle Quellen auf neue Versionen prüfen\nkeywords: []\nsourceHints: []\nids: []\n"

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
