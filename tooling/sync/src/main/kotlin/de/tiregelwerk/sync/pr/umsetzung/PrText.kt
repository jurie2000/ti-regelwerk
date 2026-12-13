package de.tiregelwerk.sync.pr.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.abnahme.umsetzung.AbnahmeInput
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.review.umsetzung.ReviewFiles
import de.tiregelwerk.sync.review.umsetzung.ReviewInput
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories

/**
 * `pr-text`: baut nach dem `fix` den PR-Text neu, damit die Hauptsitzung ihn nicht von Hand umbaut. Er besteht aus dem
 * aktuellen `proposal.md` (der `bearbeiter` bringt es im `fix` auf den neuen Stand), den Zahlen der Review-Runde
 * (Checkliste aus `review-answer.yaml`, Befunde aus `review/<pr>.yaml`) und dem Prüfbericht aus `pr-body.md`.
 * Geschrieben nach `runs/<id>/abnahme/pr-text.md`.
 */
internal object PrText {
    private const val SEP = "\n\n---\n\n"
    private val SEVERITIES = listOf("hoch", "mittel", "niedrig")
    private val STATES = listOf("behoben", "widerlegt", "offen")

    fun run(
        root: Path,
        runId: String,
    ): Path {
        val dir = RunFiles.runDir(root, runId)
        val proposal = Files.readString(required(dir.resolve("proposal.md"))).trimEnd()
        val body = Files.readString(required(dir.resolve("pr-body.md")))
        val at = body.indexOf("$SEP## Prüfbericht")
        require(at >= 0) { "pr-body.md in $dir enthält keinen Prüfbericht (Schritt pr zuerst)" }
        val report = body.substring(at + SEP.length).trimEnd()
        val pr = ReviewInput.pr(dir)
        val listFile = required(root.resolve("review/$pr.yaml"))
        val list = RunFiles.reading("review/$pr.yaml") { RunFiles.yaml.readTree(listFile.toFile()) }
        require(list["pr"]?.asInt() == pr) { "review/$pr.yaml: pr weicht von state.json ab ($pr): falsche Liste?" }
        val answerFile = required(dir.resolve(ReviewFiles.ANSWER))
        val answer = RunFiles.reading(ReviewFiles.ANSWER) { RunFiles.yaml.readTree(answerFile.toFile()) }
        val text =
            "$proposal\n\n## Review\n\n### Checkliste\n\n${checklist(answer)}\n\n### Befunde der Review-Runde\n\n${findings(list)}" +
                "$SEP$report\n"
        require(text.length <= Pr.MAX_BODY) { "PR-Text zu lang (${text.length} Zeichen, höchstens ${Pr.MAX_BODY})" }
        val file = dir.resolve(AbnahmeInput.DIR).createDirectories().resolve(AbnahmeInput.PR_TEXT)
        Files.writeString(file, text)
        return file
    }

    /** Je Sicht die Zahl der Antworten `ok`, `befund` und `nicht betroffen` über alle geänderten Einträge. */
    private fun checklist(answer: JsonNode): String {
        val rows = answer["checkliste"]?.toList().orEmpty().mapNotNull { it["antworten"] }
        if (rows.isEmpty()) return "Keine Antworten in ${ReviewFiles.ANSWER}."
        val counts = ReviewFiles.ROWS_BY_SIGHT.keys.associateWith { mutableMapOf("ok" to 0, "befund" to 0, "nicht betroffen" to 0) }
        for (entry in rows) {
            entry.fieldNames().forEach { key ->
                val row = key.toIntOrNull() ?: return@forEach
                if (row !in ReviewFiles.ROWS) return@forEach
                val value = entry[key].asText().trim()
                val kind =
                    if (value.startsWith("ok")) {
                        "ok"
                    } else if (value.startsWith("befund")) {
                        "befund"
                    } else {
                        "nicht betroffen"
                    }
                counts.getValue(ReviewFiles.sightOf(row)).merge(kind, 1, Int::plus)
            }
        }
        return counts.entries.joinToString("\n") { (sight, c) ->
            "- $sight: ok ${c.getValue("ok")}, befund ${c.getValue("befund")}, nicht betroffen ${c.getValue("nicht betroffen")}"
        }
    }

    private fun findings(list: JsonNode): String {
        val items = list["befunde"]?.toList().orEmpty()
        if (items.isEmpty()) return "Keine Befunde."

        fun count(
            field: String,
            value: String,
        ) = items.count { it[field]?.asText() == value }
        return "${items.size} Befunde: ${SEVERITIES.joinToString(", ") { "${count("schwere", it)} $it" }}. " +
            "Status: ${STATES.joinToString(", ") { "${count("status", it)} $it" }}."
    }

    private fun required(file: Path) = file.also { require(Files.isRegularFile(it)) { "pr-text: ${it.fileName} fehlt in ${it.parent}" } }
}
