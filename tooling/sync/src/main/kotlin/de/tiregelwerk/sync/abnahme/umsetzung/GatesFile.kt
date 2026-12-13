package de.tiregelwerk.sync.abnahme.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import de.tiregelwerk.sync.gemeinsam.umsetzung.ProcResult
import de.tiregelwerk.sync.gemeinsam.umsetzung.Refs
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.io.path.createDirectories
import kotlin.io.path.isDirectory

/**
 * `gates`: führt die Gates des Skills `review-ablauf` (Schritt 1) aus und schreibt `runs/<id>/abnahme/gates.txt`, damit die
 * Abnahme eine feste Form liest: erste Zeile der Stand HEAD, dann je Gate `grün` oder `rot`, dazu der Datenlint.
 * Den Benchmark misst nur die CI.
 */
internal object GatesFile {
    /** Ein vollständiges `./gradlew check` braucht mehrere Minuten, mehr als die 120 Sekunden von [SystemRunner]. */
    private val LONG = Runner { dir, cmd -> SystemRunner.run(dir, cmd, Duration.ofMinutes(20)) }
    private const val TAIL_LINES = 5

    private class Gate(
        val name: String,
        val cmd: List<String>,
    )

    /** Schreibt `gates.txt` für HEAD; liefert die Namen der roten Gates (leer heißt alle grün). */
    fun run(
        root: Path,
        runId: String,
        base: String,
        runner: Runner = LONG,
    ): List<String> {
        val dir = RunFiles.runDir(root, runId)
        require(dir.isDirectory()) { "Lauf fehlt: $dir" }
        val out = dir.resolve(AbnahmeInput.DIR).createDirectories()
        // Bricht der Lauf unten ab, darf keine Datei eines früheren HEAD liegen bleiben.
        Files.deleteIfExists(out.resolve(AbnahmeInput.GATES))
        Refs.requireBase(base)
        val git = Git(runner, "gates")
        require(git.ok(root, "status", "--porcelain", "--untracked-files=no").isBlank()) {
            "gates: uncommittete Änderungen an versionierten Dateien in $root: erst committen, die Ergebnisse gelten für HEAD"
        }
        val head = git.ok(root, "rev-parse", "HEAD")
        val dataChanged = git.ok(root, "diff", "--name-only", "$base...HEAD", "--", "data").isNotBlank()
        val gradle = listOf("./gradlew", "--offline", "-q", "--console=plain")
        val gates =
            listOf(
                Gate("./gradlew check koverXmlReport", gradle + listOf("check", "koverXmlReport")),
                Gate("./gradlew :tooling:gates:coverage -Pbase=$base", gradle + listOf(":tooling:gates:coverage", "-Pbase=$base")),
                Gate(
                    "./gradlew :tooling:validate:run --args=\". --base $base\"",
                    gradle + listOf(":tooling:validate:run", "--args=. --base $base"),
                ),
            )
        val lines = mutableListOf("${AbnahmeInput.HEAD_LINE_PREFIX}$head")
        val red = mutableListOf<String>()
        var validator = ""
        for (gate in gates) {
            val result = runCatching { runner.run(root, gate.cmd) }.getOrElse { ProcResult(-1, "", it.message.orEmpty()) }
            if (gate === gates.last()) validator = if (result.exit == 0) "grün" else "rot"
            if (result.exit == 0) {
                val coverage = result.out.lines().firstOrNull { it.startsWith("Abdeckung") }
                lines += "${gate.name}: grün" + (coverage?.let { ", $it" } ?: "")
            } else {
                red += gate.name
                lines += "${gate.name}: rot (Exit ${result.exit})"
                lines +=
                    (result.err + result.out)
                        .lines()
                        .filter { it.isNotBlank() }
                        .takeLast(TAIL_LINES)
                        .map { "  $it" }
            }
        }
        lines +=
            if (dataChanged) {
                "Datenlint: Teil des Validators (data/ geändert), Validator $validator"
            } else {
                "Datenlint: nicht betroffen, der PR ändert nichts in data/"
            }
        lines += "Benchmark: CI-Job validate, nicht lokal"
        Files.writeString(out.resolve(AbnahmeInput.GATES), lines.joinToString("\n") + "\n")
        return red
    }
}
