package de.tiregelwerk.sync.review.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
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
 * Der Aufruf kommt nach dem Schreiben der Befundliste und vor dem ersten Fix. Vorhandene Dateien überschreibt er nie, sie halten den
 * Stand von `fix`. Für Pflege-Läufe schreibt `review-list` dieselben Dateien.
 */
internal object ReviewInit {
    fun init(
        root: Path,
        pr: Int,
        runner: Runner = SystemRunner,
    ): ReviewInitResult {
        val list = root.resolve("review/$pr.yaml")
        require(Files.isRegularFile(list)) { "review-init: review/$pr.yaml gibt es nicht, die Befundliste zuerst schreiben" }
        val inFile = RunFiles.yaml.readTree(list.toFile())["pr"]?.asInt()
        require(inFile == pr) { "review-init: review/$pr.yaml hat pr $inFile, erwartet $pr" }
        val dir = RunFiles.runDir(root, "review-$pr")
        val copy = dir.resolve(ReviewFiles.STAND)
        val commitFile = dir.resolve(ReviewFiles.COMMIT)
        require(!Files.exists(copy) && !Files.exists(commitFile)) {
            "review-init: ${ReviewFiles.STAND} oder ${ReviewFiles.COMMIT} in runs/review-$pr gibt es schon: nicht überschreiben, sie halten den Stand von fix"
        }
        val commit = Git(runner, "review-init").ok(root, "rev-parse", "HEAD")
        require(ReviewFiles.HASH.matches(commit)) { "review-init: git rev-parse HEAD in $root lieferte keinen Commit-Hash: $commit" }
        Files.createDirectories(dir)
        // Zuerst der Commit: scheitert die Kopie, fehlt nur diese, und die Sperre „schon vorhanden“ greift erst mit beiden.
        Files.writeString(commitFile, "$commit\n")
        Files.copy(list, copy)
        return ReviewInitResult(copy, commitFile)
    }
}
