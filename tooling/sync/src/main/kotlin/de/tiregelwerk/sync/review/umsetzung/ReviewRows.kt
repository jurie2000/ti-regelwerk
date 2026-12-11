package de.tiregelwerk.sync.review.umsetzung

import java.util.SortedMap

/** Vorabprüfung einer Datei: Werte der Zeilen 10 bis 12 und die objektiven Regelverstöße dazu. */
internal class ReviewRows {
    private val values: SortedMap<Int, String> = sortedMapOf()
    private val findings = mutableListOf<Map<String, Any>>()

    fun problem(
        row: Int,
        ort: String,
        befund: String,
        fix: String,
    ) {
        values[row] = "befund"
        findings += linkedMapOf("zeile" to row, "ort" to ort, "befund" to befund, "fix" to fix)
    }

    /** `ok` oder `nicht betroffen`, außer die Zeile hat schon einen Befund. */
    fun settle(
        row: Int,
        applies: Boolean,
    ) {
        values.putIfAbsent(row, if (applies) "ok" else "nicht betroffen")
    }

    fun entry(file: String): Map<String, Any> =
        linkedMapOf("eintrag" to file, "antworten" to values.mapKeys { it.key.toString() }, "befunde" to findings)
}
