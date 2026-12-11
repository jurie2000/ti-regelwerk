package de.tiregelwerk.sync.review.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.review.umsetzung.ReviewFiles.ART_SPEC
import de.tiregelwerk.sync.review.umsetzung.ReviewFiles.MODEL

/** Zeile 11, reine Funktionen auf [FileState]. Eine Zeile ohne mögliche Aussage bleibt leer. */
internal object PreviousRule {
    /** Zeile 11 (nur `spec`, nur ein Modell-Eintrag, den es schon gab): ID gleich, `validFrom` neuer, alter Stand vorn in `previous`. */
    fun check(
        art: String,
        f: FileState,
        rows: ReviewRows,
    ) {
        if (art != ART_SPEC || !f.under(MODEL) || f.added) return rows.settle(11, false)
        val old =
            f.before.values
                .singleOrNull()
                ?.takeIf { it.path("id").asText().isNotEmpty() }
        val new =
            f.after.values
                .singleOrNull()
                ?.takeIf { it.path("id").asText().isNotEmpty() }
        // Ohne genau einen Eintrag mit ID auf beiden Seiten gibt es keinen Vergleich und keine Aussage.
        if (old == null || new == null) return
        if (old != new) previousChecks(f.file, old, new, rows)
        rows.settle(11, old != new)
    }

    private fun previousChecks(
        file: String,
        old: JsonNode,
        new: JsonNode,
        rows: ReviewRows,
    ) {
        val id = old.path("id").asText()
        if (new.path("id").asText() != id) {
            rows.problem(11, "$file:id", "Die ID $id wurde in ${new.path("id").asText()} geändert", "id auf $id zurücksetzen")
            return
        }
        val from = new.path("validFrom").asText()
        val oldFrom = old.path("validFrom").asText()
        if (from <= oldFrom) {
            rows.problem(
                11,
                "$file:validFrom",
                "validFrom ${from.ifEmpty { "(fehlt)" }} ist nicht neuer als der alte Stand ${oldFrom.ifEmpty { "(fehlt)" }}",
                "validFrom auf das Datum der neuen Fassung setzen",
            )
        }
        val olds = old.path("previous").toList()
        val news = new.path("previous").toList()
        if (news.size != olds.size + 1 || news.drop(1) != olds) {
            rows.problem(
                11,
                "$file:previous",
                "previous hat nicht genau einen neuen Stand vorn und die älteren unverändert dahinter",
                STATE_FIX,
            )
            return
        }
        val wrong = stateDeviations(news.first(), old, new)
        if (wrong.isNotEmpty()) {
            rows.problem(
                11,
                "$file:previous",
                "Erster Stand in previous: ${wrong.sorted().joinToString("; ")}",
                STATE_FIX,
            )
        }
    }

    /**
     * Abweichungen des neuen ersten Standes von `validFrom`, `validUntil`, `basedOn`, `status` und den geänderten Feldern des alten
     * Standes. Ein Feld, das nur im neuen Stand vorkommt, hat im alten keinen Wert: `rules/daten.md` regelt es nicht, Auslassen und
     * Aufführen sind beide zulässig.
     */
    private fun stateDeviations(
        state: JsonNode,
        old: JsonNode,
        new: JsonNode,
    ): List<String> {
        val onlyNew = new.fieldNames().asSequence().toSet() - old.fieldNames().asSequence().toSet()
        val changed = old.fieldNames().asSequence().filter { it !in NOT_IN_STATE && old.path(it) != new.path(it) }
        val expected = (listOf("validFrom", "validUntil", "basedOn", "status") + changed).toSet()
        val actual = state.fieldNames().asSequence().toSet() - onlyNew
        return (actual - expected).map { "$it ist nicht geändert" } + (expected - actual).map { "$it fehlt" } +
            (actual.intersect(expected) - "validUntil").filter { state.path(it) != old.path(it) }.map { "$it weicht vom alten Stand ab" }
    }

    private const val STATE_FIX =
        "den alten Stand mit validFrom, validUntil, den geänderten Feldern, basedOn und status vorn in previous eintragen"

    /** Felder, die nie als „geändertes Feld“ in einem alten Stand stehen. */
    private val NOT_IN_STATE = setOf("id", "validFrom", "validUntil", "revision", "lastChange", "previous", "basedOn", "status")
}
