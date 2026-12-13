package de.tiregelwerk.sync.abnahme.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.pr.umsetzung.Pr
import de.tiregelwerk.sync.review.umsetzung.ReviewFiles
import de.tiregelwerk.sync.review.umsetzung.ReviewInput
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories

/**
 * `pr-text`: baut nach dem `fix` den PR-Text neu, damit die Hauptsitzung ihn nicht von Hand umbaut. Er besteht aus dem
 * aktuellen `proposal.md` (der `bearbeiter` bringt es im `fix` auf den neuen Stand), den Zahlen der Review-Runde
 * (Checkliste aus `review-answer.yaml`, Befunde aus `review/<pr>.yaml`) und dem Prüfbericht aus `pr-body.md`.
 * Geschrieben nach `runs/<id>/abnahme/pr-text.md`. Unbekannte Werte in Checkliste oder Befunden brechen ab, statt still
 * in einer Zahl zu verschwinden.
 */
internal object PrText {
    private val SEVERITIES = listOf("hoch", "mittel", "niedrig")
    private val STATES = listOf("behoben", "widerlegt", "offen")
    private val BEFUND_ID = Regex("B-[0-9]{2,3}")
    private const val OK = "ok"
    private const val FINDING = "befund"
    private const val NOT_AFFECTED = "nicht betroffen"

    fun run(
        root: Path,
        runId: String,
    ): Path {
        val dir = RunFiles.runDir(root, runId)
        val proposal = Files.readString(required(dir.resolve(Pr.PROPOSAL_FILE))).trimEnd()
        val body = Files.readString(required(dir.resolve(Pr.BODY_FILE)))
        val report = requireNotNull(Pr.reportOf(body)) { "${Pr.BODY_FILE} in $dir enthält keinen Prüfbericht (Schritt pr zuerst)" }
        val pr = ReviewInput.pr(dir)
        val listFile = required(root.resolve("review/$pr.yaml"))
        val list = RunFiles.reading("review/$pr.yaml") { RunFiles.yaml.readTree(listFile.toFile()) }
        require(list["pr"]?.asInt() == pr) { "review/$pr.yaml: pr weicht von state.json ab ($pr): falsche Liste?" }
        val answerFile = required(dir.resolve(ReviewFiles.ANSWER))
        val answer = RunFiles.reading(ReviewFiles.ANSWER) { RunFiles.yaml.readTree(answerFile.toFile()) }
        val text =
            Pr.joinReport(
                "$proposal\n\n## Review\n\n### Checkliste\n\n${checklist(answer)}\n\n### Befunde der Review-Runde\n\n${findings(list, pr)}",
                report,
            ) + "\n"
        Pr.requireFits(text)
        val file = dir.resolve(AbnahmeInput.DIR).createDirectories().resolve(AbnahmeInput.PR_TEXT)
        Files.writeString(file, text)
        return file
    }

    /** Je Sicht die Zahl der Antworten `ok`, `befund` und `nicht betroffen` über alle geänderten Einträge. */
    private fun checklist(answer: JsonNode): String {
        val entries = answer["checkliste"]?.toList().orEmpty().mapNotNull { it["antworten"] }
        if (entries.isEmpty()) return "Keine Antworten in ${ReviewFiles.ANSWER}."
        val counts = ReviewFiles.ROWS_BY_SIGHT.keys.associateWith { linkedMapOf(OK to 0, FINDING to 0, NOT_AFFECTED to 0) }
        entries.forEachIndexed { n, entry ->
            entry.fieldNames().forEach { key ->
                val row = key.toIntOrNull()
                require(
                    row != null && row in ReviewFiles.ROWS,
                ) { "${ReviewFiles.ANSWER}: Eintrag ${n + 1}: Zeile $key gehört zu keiner Sicht" }
                val kind = answerKind(entry[key].asText().trim())
                requireNotNull(kind) {
                    "${ReviewFiles.ANSWER}: Eintrag ${n + 1}: Zeile $row hat keinen gültigen Wert (ok, befund <ID> oder nicht betroffen)"
                }
                counts.getValue(ReviewFiles.sightOf(row)).merge(kind, 1, Int::plus)
            }
        }
        return counts.entries.joinToString("\n") { (sight, c) ->
            "- $sight: ok ${c.getValue(OK)}, befund ${c.getValue(FINDING)}, nicht betroffen ${c.getValue(NOT_AFFECTED)}"
        }
    }

    private fun answerKind(value: String): String? =
        when {
            value == OK -> OK
            value == NOT_AFFECTED -> NOT_AFFECTED
            value == FINDING || value.startsWith("$FINDING ") -> FINDING
            else -> null
        }

    private fun findings(
        list: JsonNode,
        pr: Int,
    ): String {
        val items = list["befunde"]?.toList().orEmpty()
        if (items.isEmpty()) return "Keine Befunde."
        items.forEachIndexed { n, it ->
            require(it["schwere"]?.asText() in SEVERITIES && it["status"]?.asText() in STATES) {
                "review/$pr.yaml: Befund ${it["id"]?.asText()?.takeIf { id ->
                    BEFUND_ID.matches(id)
                } ?: (n + 1)}: schwere oder status fehlt oder ist unbekannt"
            }
        }

        fun count(
            field: String,
            value: String,
        ) = items.count { it[field]?.asText() == value }
        return "${items.size} Befunde: ${SEVERITIES.joinToString(", ") { "${count("schwere", it)} $it" }}. " +
            "Status: ${STATES.joinToString(", ") { "${count("status", it)} $it" }}."
    }

    private fun required(file: Path) = file.also { require(Files.isRegularFile(it)) { "pr-text: ${it.fileName} fehlt in ${it.parent}" } }
}
