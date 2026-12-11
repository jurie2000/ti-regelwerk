package de.tiregelwerk.sync.review.umsetzung

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.pruefung.requireCheck
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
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
 * und legt die Kopie `runs/<id>/review-stand.yaml` an. Eine Sicht ist `geprueft`, wenn für irgendeinen Eintrag eine
 * ihrer Zeilen nicht `nicht betroffen` ist oder ein Befund zu ihr gehört, sonst `nicht-betroffen` mit festem Grund.
 */
internal object ReviewList {
    const val NOT_AFFECTED = "alle Zeilen für alle Einträge nicht betroffen"

    fun list(
        root: Path,
        runId: String,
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
        val machine = ReviewFiles.machineRows(input)
        val all =
            findings.map { f ->
                finding(f.str("id"), f.str("sicht"), f.str("schwere"), f.str("ort"), f.str("regel"), f.str("befund"), f.str("fix"))
            } +
                machineFindings(input, findings)
        val list =
            mapOf(
                "pr" to pr,
                "typ" to "daten",
                "art" to input.str("art"),
                "sichten" to sights(answer, findings, machine),
                "befunde" to all,
            )
        Files.createDirectories(target.parent)
        // `nachweis: null` muss in der Datei stehen (Schema), `RunFiles.yaml` lässt Nullwerte weg.
        RunFiles.yaml
            .copy()
            .setSerializationInclusion(JsonInclude.Include.ALWAYS)
            .writeValue(target.toFile(), list)
        Files.copy(target, copy, StandardCopyOption.REPLACE_EXISTING)
        return ReviewListResult(target, copy, all.size)
    }

    private fun finding(
        id: String?,
        sight: String?,
        severity: String?,
        ort: String?,
        rule: String?,
        text: String?,
        fix: String?,
    ) = linkedMapOf(
        "id" to id,
        "sicht" to sight,
        "schwere" to severity,
        "ort" to ort,
        "regel" to rule,
        "befund" to text,
        "fix" to fix,
        "status" to "offen",
        "nachweis" to null,
    )

    /** Befunde des Werkzeugs (Zeilen 10 bis 12) bekommen die nächsten freien IDs nach denen des `pruefer`. */
    private fun machineFindings(
        input: JsonNode,
        taken: List<JsonNode>,
    ): List<Map<String, String?>> {
        var last = taken.maxOfOrNull { it.str("id")!!.removePrefix("B-").toInt() } ?: 0
        return input.list("maschinell").flatMap { it.list("befunde") }.map { f ->
            finding(
                "B-%02d".format(++last),
                ReviewFiles.sightOf(f["zeile"].asInt()),
                "hoch",
                f.str("ort"),
                "CLAUDE.md",
                f.str("befund"),
                f.str("fix"),
            )
        }
    }

    private fun sights(
        answer: JsonNode,
        findings: List<JsonNode>,
        machine: Map<String, Map<Int, String>>,
    ): List<Map<String, String>> {
        val answers =
            answer.list("checkliste").map { e ->
                ReviewFiles.ROWS.associateWith { row -> machine[e.str("eintrag")]?.get(row) ?: e["antworten"][row.toString()].asText() }
            }
        return ReviewFiles.ROWS_BY_SIGHT.map { (sight, rows) ->
            val touched = answers.any { a -> rows.any { a.getValue(it) != "nicht betroffen" } }
            if (touched || findings.any { it.str("sicht") == sight }) {
                mapOf("sicht" to sight, "ergebnis" to "geprueft")
            } else {
                mapOf("sicht" to sight, "ergebnis" to "nicht-betroffen", "grund" to NOT_AFFECTED)
            }
        }
    }
}
