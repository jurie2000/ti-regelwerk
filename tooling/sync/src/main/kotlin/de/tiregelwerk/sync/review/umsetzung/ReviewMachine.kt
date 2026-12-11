package de.tiregelwerk.sync.review.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import java.nio.file.Files
import java.nio.file.Path
import java.util.SortedMap
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile

/**
 * Maschinenteil der Zeilen 10 bis 12 des `pruefer` (Sicht `aenderungsart`), je geänderter Datei gegen den Stand der
 * Basis (`git show <merge-base>:<pfad>`). Zeile 10 ist nur bei einem Verstoß entschieden (`befund`); ob die Art
 * fachlich stimmt, bleibt beim `pruefer`. Zeile 11 (nur `spec`) und 12 (nur `korrektur`) sind ganz entschieden.
 * Nicht geprüft: das Datum von `validUntil` im alten Stand, dazu gibt es keine Regel.
 */
internal class ReviewMachine(
    private val root: Path,
    private val proposal: Path,
    private val art: String,
    private val git: Git,
    base: String,
) {
    private val mergeBase = git.ok(root, "merge-base", base, "HEAD")
    private val added =
        git.ok(root, "diff", "--name-only", "--no-renames", "--diff-filter=A", "$base...HEAD", "--", "data/").lines().toSet()

    /** Einträge des Modells: ID und die Fakten in `basedOn`. */
    private val model by lazy {
        Files.walk(root.resolve("data/model")).use { s ->
            s.filter { it.isRegularFile() && it.extension == "yaml" }.toList().map { RunFiles.yaml.readTree(it.toFile()) }
        }
    }
    private val proposalText by lazy { if (proposal.isRegularFile()) Files.readString(proposal) else "" }

    private class Rows {
        val values: SortedMap<Int, String> = sortedMapOf()
        val findings = mutableListOf<Map<String, Any>>()

        fun problem(
            row: Int,
            ort: String,
            befund: String,
            fix: String,
        ) {
            values[row] = "befund"
            findings += linkedMapOf("zeile" to row, "ort" to ort, "befund" to befund, "fix" to fix)
        }

        fun settle(
            row: Int,
            applies: Boolean,
        ) {
            values.putIfAbsent(row, if (applies) "ok" else "nicht betroffen")
        }
    }

    fun answers(changed: List<String>): List<Map<String, Any>> = changed.map { answer(it) }

    private fun answer(file: String): Map<String, Any> {
        val after = entries(Files.readString(root.resolve(file)))
        val before = if (file in added) emptyMap() else entries(git.ok(root, "show", "$mergeBase:$file"))
        val touched = after.filter { (id, node) -> before[id] != node }
        val rows = Rows()
        touched.forEach { (id, node) ->
            val type = node.path("lastChange").path("type").asText()
            if (type != art) {
                rows.problem(
                    10,
                    "$file:$id",
                    "Eintrag $id hat lastChange.type ${type.ifEmpty { "(fehlt)" }}, der Lauf hat den Modus $art",
                    "lastChange.type auf $art setzen oder die Änderung in einen PR der passenden Art verschieben",
                )
            }
        }
        val old = before.values.singleOrNull().takeIf { file.startsWith(MODEL) }
        val new = after.values.singleOrNull().takeIf { file.startsWith(MODEL) }
        val comparable = art == "spec" && old != null && new != null && old != new
        if (comparable) previous(file, old!!, new!!, rows)
        rows.settle(11, comparable)
        if (art == "korrektur") correction(file, touched, before, rows)
        rows.settle(12, art == "korrektur")
        return linkedMapOf(
            "eintrag" to file,
            "antworten" to rows.values.mapKeys { it.key.toString() },
            "befunde" to rows.findings,
        )
    }

    /** Zeile 11: ID gleich, `validFrom` neuer, der alte Stand vorn in `previous:` und die älteren unverändert dahinter. */
    private fun previous(
        file: String,
        old: JsonNode,
        new: JsonNode,
        rows: Rows,
    ) {
        val id = old.path("id").asText()
        if (new.path("id").asText() != id) {
            rows.problem(11, "$file:id", "Die ID $id wurde in ${new.path("id").asText()} geändert", "id auf $id zurücksetzen")
            return
        }
        if (new.path("validFrom").asText() <= old.path("validFrom").asText()) {
            rows.problem(
                11,
                "$file:validFrom",
                "validFrom ${new.path("validFrom").asText()} ist nicht neuer als der alte Stand ${old.path("validFrom").asText()}",
                "validFrom auf das Datum der neuen Fassung setzen",
            )
        }
        val olds = old.path("previous").toList()
        val news = new.path("previous").toList()
        val fix = "den alten Stand mit validFrom, validUntil, den geänderten Feldern, basedOn und status vorn in previous eintragen"
        if (news.size != olds.size + 1 || news.drop(1) != olds) {
            rows.problem(11, "$file:previous", "previous hat nicht genau einen neuen Stand vorn und die älteren unverändert dahinter", fix)
            return
        }
        val state = news.first()
        val changedFields = old.fieldNames().asSequence().filter { it !in NOT_IN_STATE && old.path(it) != new.path(it) }
        val expected = (listOf("validFrom", "validUntil", "basedOn", "status") + changedFields).toSet()
        val actual = state.fieldNames().asSequence().toSet()
        val wrong =
            (actual - expected).map { "$it ist nicht geändert" } + (expected - actual).map { "$it fehlt" } +
                (
                    actual.intersect(
                        expected,
                    ) - "validUntil"
                ).filter { state.path(it) != old.path(it) }.map { "$it weicht vom alten Stand ab" }
        if (wrong.isNotEmpty()) rows.problem(11, "$file:previous", "Erster Stand in previous: ${wrong.sorted().joinToString("; ")}", fix)
    }

    /** Zeile 12: Berichtigung nennt die abhängigen Einträge im Entwurf, Lücke und Berichtigung lassen Gültigkeit und Bestand an Einträgen. */
    private fun correction(
        file: String,
        touched: Map<String, JsonNode>,
        before: Map<String, JsonNode>,
        rows: Rows,
    ) {
        if (file in added && (file.startsWith(MODEL) || file.startsWith(SOURCES))) {
            rows.problem(
                12,
                file,
                "Eine korrektur legt keinen neuen Eintrag und keine neue Quelle an",
                "Datei entfernen, den Inhalt in einen PR der Art neu oder spec verschieben",
            )
        }
        touched.forEach { (id, node) ->
            if (file.startsWith(FACTS) && node.path("lastChange").path("type").asText() == "korrektur") {
                if (id in before) corrected(file, id, rows) else gap(file, id, node, rows)
            }
            val old = before[id]
            if (file.startsWith(MODEL) && old != null) {
                listOf("validFrom", "validUntil").filter { old.path(it) != node.path(it) }.forEach {
                    rows.problem(
                        12,
                        "$file:$it",
                        "Eine korrektur ändert $it von $id",
                        "$it auf den Stand ${old.path(it).asText("(leer)")} zurücksetzen",
                    )
                }
            }
        }
    }

    private fun corrected(
        file: String,
        fact: String,
        rows: Rows,
    ) {
        val unnamed = dependents(fact).filter { !Regex("(?<![\\w-])${Regex.escape(it)}(?![\\w-])").containsMatchIn(proposalText) }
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
        rows: Rows,
    ) {
        if (node.path("revision").asInt() != 1) {
            rows.problem(12, "$file:$fact", "Der neue Fakt $fact aus einer Lücke hat nicht revision 1", "revision auf 1 setzen")
        }
        if ("Lücke" !in node.path("lastChange").path("note").asText()) {
            rows.problem(12, "$file:$fact", "Die note von $fact nennt keine Lücke", "in lastChange.note „Lücke“ nennen")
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

    private fun dependents(fact: String) =
        model.filter { e -> e.path("basedOn").any { it.asText() == fact } }.map { it.path("id").asText() }

    private fun entries(text: String): Map<String, JsonNode> {
        val tree = RunFiles.yaml.readTree(text)
        return (if (tree.isArray) tree.toList() else listOf(tree)).associateBy { it.path("id").asText() }
    }

    private companion object {
        const val MODEL = "data/model/"
        const val FACTS = "data/facts/"
        const val SOURCES = "data/sources/"

        /** Felder, die nie als „geändertes Feld“ in einem alten Stand stehen. */
        val NOT_IN_STATE = setOf("id", "validFrom", "validUntil", "revision", "lastChange", "previous", "basedOn", "status")
    }
}
