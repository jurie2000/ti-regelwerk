package de.tiregelwerk.sync.review.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str

/**
 * Dateien und Sichten des Schritts `review`. Die fünf Sichten und ihre Zeilen stehen auch in
 * `.claude/agents/pruefer.md` und (als Namen) in `schema/review.json`; `ReviewSightsTest` hält sie gleich.
 */
internal object ReviewFiles {
    const val INPUT = "review-input.yaml"
    const val ANSWER = "review-answer.yaml"

    /** Kopie der Befundliste im Lauf, Fixpunkt für den Vergleich nach `fix`. */
    const val STAND = "review-stand.yaml"

    val ROWS_BY_SIGHT =
        linkedMapOf(
            "belege" to 1..3,
            "einheitlichkeit" to 4..7,
            "vollstaendigkeit" to 8..9,
            "aenderungsart" to 10..12,
            "llm" to 13..14,
        )

    val ROWS = ROWS_BY_SIGHT.values.flatMap { it }

    /** Zeilen der Sicht `aenderungsart`, die das Werkzeug ganz oder teilweise entscheidet (`maschinell` in der Eingabe). */
    val MACHINE_ROWS = ROWS_BY_SIGHT.getValue("aenderungsart")
    val MACHINE_VALUES = setOf("ok", "nicht betroffen", "befund")

    /** Arten, die der Modus des Auftrags liefert (`RunFiles.mode`). */
    val ARTS = setOf("neu", "spec", "korrektur")

    /** Je Datei die vom Werkzeug entschiedenen Zeilen und ihr Wert; die Form prüft `check --step review`. */
    fun machineRows(input: JsonNode): Map<String, Map<Int, String>> =
        input.list("maschinell").associate { e ->
            val rows = e["antworten"]
            e.str("eintrag").orEmpty() to
                rows
                    ?.fieldNames()
                    ?.asSequence()
                    ?.mapNotNull { k -> k.toIntOrNull()?.let { it to rows[k].asText() } }
                    ?.toMap()
                    .orEmpty()
        }

    fun sightOf(row: Int) = ROWS_BY_SIGHT.entries.first { row in it.value }.key
}
