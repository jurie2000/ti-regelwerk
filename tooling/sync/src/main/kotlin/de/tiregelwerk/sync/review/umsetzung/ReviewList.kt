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
 * und legt die Kopie `runs/<id>/review-stand.yaml` und den geprüften Commit `runs/<id>/review-commit.txt` an; die Befunde
 * der Vorabprüfung (`maschinell`) kommen nach denen des `pruefer`. Eine Sicht ist `geprueft`, wenn für irgendeinen Eintrag
 * eine ihrer Zeilen (Antwort des `pruefer` oder der Vorabprüfung) nicht `nicht betroffen` ist oder ein Befund zu ihr gehört,
 * sonst `nicht-betroffen` mit festem Grund.
 */
internal object ReviewList {
    const val NOT_AFFECTED = "alle Zeilen für alle Einträge nicht betroffen"

    /** Schwere und Regel der Befunde je Zeile der Vorabprüfung. */
    private class Basis(
        val severity: String,
        val rule: String,
    )

    /**
     * Schwere nach `rules/review-code.md` („Befunde“) und `pruefer.md`: `hoch` ist eine falsche Änderungsart (Zeile 10, und Zeile 12,
     * wo eine korrektur Gültigkeit, Bestand oder `previous` anfasst), `mittel` ein Verstoß gegen den Datenvertrag (Zeile 11,
     * `rules/daten.md#previous`).
     */
    private val MACHINE_BASIS =
        mapOf(
            10 to Basis("hoch", "CLAUDE.md"),
            11 to Basis("mittel", "rules/daten.md#previous"),
            12 to Basis("hoch", "CLAUDE.md"),
        )

    private class ListedFinding(
        val id: String?,
        val sight: String?,
        val severity: String?,
        val ort: String?,
        val rule: String?,
        val text: String?,
        val fix: String?,
    ) {
        fun toMap() =
            linkedMapOf(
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
    }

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
        require(ReviewFiles.HASH.matches(commit)) { "review-list: git rev-parse HEAD in $root lieferte keinen Commit-Hash: $commit" }
        val machine = ReviewFiles.machineRows(input)
        val all = findings.map { it.toListed() } + machineFindings(input, findings)
        val list =
            mapOf(
                "pr" to pr,
                "typ" to "daten",
                "art" to input.str("art"),
                "sichten" to sights(answer, findings, machine),
                "befunde" to all.map { it.toMap() },
            )
        // Zuerst: scheitert später etwas, bleibt die Sperre „schon vorhanden“ ungesetzt und ein neuer Aufruf holt alles nach.
        Files.writeString(dir.resolve(ReviewFiles.COMMIT), "$commit\n")
        Files.createDirectories(target.parent)
        // `nachweis: null` muss in der Datei stehen (Schema), `RunFiles.yaml` lässt Nullwerte weg.
        RunFiles.yaml
            .copy()
            .setSerializationInclusion(JsonInclude.Include.ALWAYS)
            .writeValue(target.toFile(), list)
        Files.copy(target, copy, StandardCopyOption.REPLACE_EXISTING)
        return ReviewListResult(target, copy, all.size)
    }

    private fun JsonNode.toListed() =
        ListedFinding(str("id"), str("sicht"), str("schwere"), str("ort"), str("regel"), str("befund"), str("fix"))

    /** Befunde der Vorabprüfung bekommen die nächsten freien IDs nach denen des `pruefer`. */
    private fun machineFindings(
        input: JsonNode,
        taken: List<JsonNode>,
    ): List<ListedFinding> {
        var last = taken.mapNotNull { it.str("id")?.removePrefix("B-")?.toIntOrNull() }.maxOrNull() ?: 0
        return input.list("maschinell").flatMap { it.list("befunde") }.map { f ->
            val row = f["zeile"].asInt()
            val basis = MACHINE_BASIS.getValue(row)
            ListedFinding(
                "B-%02d".format(++last),
                ReviewFiles.sightOf(row),
                basis.severity,
                f.str("ort"),
                basis.rule,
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
                ReviewFiles.ROWS.associateWith { row ->
                    listOfNotNull(machine[e.str("eintrag")]?.get(row), e["antworten"][row.toString()].asText())
                }
            }
        return ReviewFiles.ROWS_BY_SIGHT.map { (sight, rows) ->
            val touched = answers.any { a -> rows.any { row -> a.getValue(row).any { it != "nicht betroffen" } } }
            if (touched || findings.any { it.str("sicht") == sight }) {
                mapOf("sicht" to sight, "ergebnis" to "geprueft")
            } else {
                mapOf("sicht" to sight, "ergebnis" to "nicht-betroffen", "grund" to NOT_AFFECTED)
            }
        }
    }
}
