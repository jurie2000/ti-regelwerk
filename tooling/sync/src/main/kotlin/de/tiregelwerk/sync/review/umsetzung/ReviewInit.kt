package de.tiregelwerk.sync.review.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** Ergebnis von `review-init`: Kopie der Befundliste und geprüfter Commit unter `runs/review-<pr>/`. */
internal data class ReviewInitResult(
    val copy: Path,
    val commit: Path,
)

/**
 * `review-init`: legt für einen PR ohne Pflege-Lauf (Code-PR, Daten-PR von Hand) die beiden Pflichtdateien der Abnahme an:
 * `runs/review-<pr>/review-stand.yaml` (Kopie von `review/<pr>.yaml`, Fixpunkt vor dem Fix) und `review-commit.txt` (`git rev-parse HEAD`).
 * Der Aufruf kommt nach dem Schreiben der Befundliste und vor dem ersten Fix, auf dem geprüften PR-Stand ohne uncommittete Änderungen
 * an versionierten Dateien. Vorhandene Dateien überschreibt er nie, sie halten den Stand von `fix`. Scheitert das Anlegen, bleibt
 * nichts zurück. Für Pflege-Läufe schreibt `review-list` dieselben Dateien.
 */
internal object ReviewInit {
    fun init(
        root: Path,
        pr: Int,
        runner: Runner = SystemRunner,
    ): ReviewInitResult {
        val list = root.resolve("review/$pr.yaml")
        require(Files.isRegularFile(list)) { "review-init: review/$pr.yaml gibt es nicht, die Befundliste zuerst schreiben" }
        val tree =
            try {
                RunFiles.yaml.readTree(list.toFile())
            } catch (e: IOException) {
                throw IllegalArgumentException(
                    "review-init: review/$pr.yaml ist kein gültiges YAML: ${e.message?.lineSequence()?.first()}",
                    e,
                )
            }
        val inFile = tree?.get("pr")
        require(inFile != null && inFile.isIntegralNumber && inFile.asInt() == pr) {
            "review-init: review/$pr.yaml hat pr ${inFile?.asText() ?: "(fehlt)"}, erwartet die Zahl $pr"
        }
        val dir = RunFiles.runDir(root, "review-$pr")
        val copy = dir.resolve(ReviewFiles.STAND)
        val commitFile = dir.resolve(ReviewFiles.COMMIT)
        require(!Files.exists(copy) && !Files.exists(commitFile)) {
            "review-init: ${ReviewFiles.STAND} oder ${ReviewFiles.COMMIT} in runs/review-$pr gibt es schon: nicht überschreiben, sie halten den Stand von fix"
        }
        val changed = Git(runner, "review-init").ok(root, "status", "--porcelain", "--untracked-files=no")
        require(changed.isBlank()) {
            "review-init: uncommittete Änderungen an versionierten Dateien in $root, der Commit hielte einen anderen Stand fest:\n$changed"
        }
        val commit = ReviewFiles.headCommit(root, runner, "review-init")
        Files.createDirectories(dir)
        try {
            Files.writeString(commitFile, "$commit\n")
            Files.copy(list, copy)
        } catch (e: IOException) {
            // Nur beide oder keine: eine einzelne Datei würde jeden neuen Aufruf sperren.
            Files.deleteIfExists(commitFile)
            Files.deleteIfExists(copy)
            throw e
        }
        return ReviewInitResult(copy, commitFile)
    }
}
