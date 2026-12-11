package de.tiregelwerk.sync.review.umsetzung

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.pruefung.requireCheck
import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import de.tiregelwerk.sync.review.pruefung.review
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Ergebnis von `review-list`: die Befundliste und ihre Kopie als Fixpunkt für den Vergleich nach dem Fix. */
internal data class ReviewListResult(
    val list: Path,
    val copy: Path,
    val findings: Int,
)

/**
 * Ergebnis des Schritts `review`: macht aus der geprüften Antwort des `pruefer` die Befundliste `review/<pr>.yaml`
 * und legt die Kopie `runs/<id>/review-stand.yaml` und den geprüften Commit `runs/<id>/review-commit.txt` an. Eine Sicht ist `geprueft`, wenn für irgendeinen Eintrag eine
 * ihrer Zeilen nicht `nicht betroffen` ist oder ein Befund zu ihr gehört, sonst `nicht-betroffen` mit festem Grund.
 */
internal object ReviewList {
    const val NOT_AFFECTED = "alle Zeilen für alle Einträge nicht betroffen"

    fun list(
        root: Path,
        runId: String,
        runner: Runner = SystemRunner,
    ): ReviewListResult {
        requireCheck(root, runId) { review() }
        val dir = RunFiles.runDir(root, runId)
        val input = RunFiles.yaml.readTree(dir.resolve(ReviewFiles.INPUT).toFile())
        val answer = RunFiles.yaml.readTree(dir.resolve(ReviewFiles.ANSWER).toFile())
        val pr = input["pr"].asInt()
        val current = ReviewInput.pr(dir)
        require(pr == current) { "${ReviewFiles.INPUT}: pr $pr weicht von state.json ab ($current), agent-input erneut ausführen" }
        val target = root.resolve("review/$pr.yaml")
        val copy = dir.resolve(ReviewFiles.STAND)
        // Ein zweiter Aufruf nach `fix` würde Status, Nachweise und den Fixpunkt zurücksetzen.
        require(!Files.exists(target) && !Files.exists(copy)) {
            "review/$pr.yaml oder ${ReviewFiles.STAND} gibt es schon: nicht überschreiben, die Liste hält den Stand von fix"
        }
        val findings = answer.list("befunde")
        val commit = Git(runner, "review-list").ok(root, "rev-parse", "HEAD")
        val list =
            mapOf(
                "pr" to pr,
                "typ" to "daten",
                "art" to input.str("art"),
                "sichten" to sights(answer, findings),
                "befunde" to findings.map { f -> findingFields(f) },
            )
        Files.createDirectories(target.parent)
        // `nachweis: null` muss in der Datei stehen (Schema), `RunFiles.yaml` lässt Nullwerte weg.
        RunFiles.yaml
            .copy()
            .setSerializationInclusion(JsonInclude.Include.ALWAYS)
            .writeValue(target.toFile(), list)
        Files.copy(target, copy, StandardCopyOption.REPLACE_EXISTING)
        Files.writeString(dir.resolve(ReviewFiles.COMMIT), "$commit\n")
        return ReviewListResult(target, copy, findings.size)
    }

    private fun findingFields(f: JsonNode) =
        linkedMapOf(
            "id" to f.str("id"),
            "sicht" to f.str("sicht"),
            "schwere" to f.str("schwere"),
            "ort" to f.str("ort"),
            "regel" to f.str("regel"),
            "befund" to f.str("befund"),
            "fix" to f.str("fix"),
            "status" to "offen",
            "nachweis" to null,
        )

    private fun sights(
        answer: JsonNode,
        findings: List<JsonNode>,
    ): List<Map<String, String>> {
        val answers = answer.list("checkliste").map { it["antworten"] }
        return ReviewFiles.ROWS_BY_SIGHT.map { (sight, rows) ->
            val touched = answers.any { a -> rows.any { a[it.toString()].asText() != "nicht betroffen" } }
            if (touched || findings.any { it.str("sicht") == sight }) {
                mapOf("sicht" to sight, "ergebnis" to "geprueft")
            } else {
                mapOf("sicht" to sight, "ergebnis" to "nicht-betroffen", "grund" to NOT_AFFECTED)
            }
        }
    }
}
