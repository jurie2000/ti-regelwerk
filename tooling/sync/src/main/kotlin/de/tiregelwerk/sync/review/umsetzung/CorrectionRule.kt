package de.tiregelwerk.sync.review.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.model.EntryFields
import de.tiregelwerk.sync.review.umsetzung.ReviewFiles.ART_KORREKTUR
import de.tiregelwerk.sync.review.umsetzung.ReviewFiles.FACTS
import de.tiregelwerk.sync.review.umsetzung.ReviewFiles.MODEL
import de.tiregelwerk.sync.review.umsetzung.ReviewFiles.SOURCES

/**
 * Zeile 12 (nur `korrektur`), reine Funktionen auf [FileState]. [dependents] liefert die IDs der Modell-Einträge, die einen
 * Fakt in `basedOn` nennen.
 */
internal class CorrectionRule(
    private val art: String,
    private val proposal: String,
    private val dependents: (String) -> List<String>,
) {
    /** Zeile 12 (nur `korrektur`): Berichtigung, Lücke, Gültigkeit und Bestand. */
    fun check(
        f: FileState,
        rows: ReviewRows,
    ) {
        if (art != ART_KORREKTUR) return rows.settle(12, false)
        if (f.added && (f.under(MODEL) || f.under(SOURCES))) {
            rows.problem(
                12,
                f.file,
                "Eine korrektur legt keinen neuen Eintrag und keine neue Quelle an",
                "Datei entfernen, den Inhalt in einen PR der Art neu oder spec verschieben",
            )
        }
        f.touched.forEach { (id, node) ->
            val old = f.before[id]
            if (f.under(FACTS)) fact(f.file, id, node, old, rows)
            if (old != null && f.under(MODEL)) validity(f.file, id, old, node, rows)
            if (old != null && old.path("previous") != node.path("previous")) {
                rows.problem(
                    12,
                    "${f.file}:$id",
                    "Eine korrektur ändert previous von $id, ein neuer Stand dort gehört zu spec",
                    "previous auf den Stand der Basis zurücksetzen oder die Änderung in einen PR der Art spec verschieben",
                )
            }
        }
        rows.settle(12, true)
    }

    /** Berichtigt ist ein Fakt, den es gab und dessen Aussage sich ändert oder der den Typ `korrektur` trägt; ein neuer mit diesem Typ füllt eine Lücke. */
    private fun fact(
        file: String,
        id: String,
        node: JsonNode,
        old: JsonNode?,
        rows: ReviewRows,
    ) {
        val type = EntryFields.lastChangeType(node)
        when {
            old == null && type == ART_KORREKTUR -> gap(file, id, node, rows)
            old != null && (type == ART_KORREKTUR || old.path("statement") != node.path("statement")) -> corrected(file, id, rows)
        }
    }

    private fun validity(
        file: String,
        id: String,
        old: JsonNode,
        node: JsonNode,
        rows: ReviewRows,
    ) {
        listOf("validFrom", "validUntil").filter { old.path(it) != node.path(it) }.forEach {
            rows.problem(
                12,
                "$file:$it",
                "Eine korrektur ändert $it von $id",
                "$it auf den Stand ${old.path(it).asText("(leer)")} zurücksetzen",
            )
        }
    }

    /** Alle Einträge mit dem Fakt in `basedOn` (Basis und Kopfstand) stehen als ganzes Wort in `proposal.md`. */
    private fun corrected(
        file: String,
        fact: String,
        rows: ReviewRows,
    ) {
        val unnamed = dependents(fact).filter { !Regex("(?<![\\w-])${Regex.escape(it)}(?![\\w-])").containsMatchIn(proposal) }
        if (unnamed.isNotEmpty()) {
            rows.problem(
                12,
                "$file:$fact",
                "Fakt $fact wurde berichtigt, diese Einträge mit dem Fakt in basedOn fehlen in proposal.md: ${unnamed.joinToString()}",
                "die Einträge in proposal.md nennen (Modell-Einträge oder Geprüft, unverändert)",
            )
        }
    }

    private fun gap(
        file: String,
        fact: String,
        node: JsonNode,
        rows: ReviewRows,
    ) {
        if (node.path("revision").asInt() != 1) {
            rows.problem(12, "$file:$fact", "Der neue Fakt $fact aus einer Lücke hat nicht revision 1", "revision auf 1 setzen")
        }
        if (ReviewFiles.GAP !in node.path("lastChange").path("note").asText()) {
            rows.problem(12, "$file:$fact", "Die note von $fact nennt keine Lücke", "in lastChange.note „${ReviewFiles.GAP}“ nennen")
        }
        if (dependents(fact).isEmpty()) {
            rows.problem(
                12,
                "$file:$fact",
                "Kein Eintrag nimmt $fact in basedOn auf",
                "$fact in basedOn der betroffenen Einträge aufnehmen",
            )
        }
    }
}
