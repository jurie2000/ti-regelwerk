package de.tiregelwerk.sync.review.umsetzung

/**
 * Dateien und Sichten des Schritts `review`. Die fünf Sichten und ihre Zeilen stehen auch in
 * `.claude/agents/pruefer.md` und (als Namen) in `schema/review.json`; `ReviewSightsTest` hält sie gleich.
 */
internal object ReviewFiles {
    const val INPUT = "review-input.yaml"
    const val ANSWER = "review-answer.yaml"

    /** Kopie der Befundliste im Lauf, Fixpunkt für den Vergleich nach `fix`. */
    const val STAND = "review-stand.yaml"

    /** Der bei `review-list` geprüfte Commit (`git rev-parse HEAD`), Anfang des Diffs der Fix-Commits für die Abnahme. */
    const val COMMIT = "review-commit.txt"

    val ROWS_BY_SIGHT =
        linkedMapOf(
            "belege" to 1..3,
            "einheitlichkeit" to 4..7,
            "vollstaendigkeit" to 8..9,
            "aenderungsart" to 10..12,
            "llm" to 13..14,
        )

    val ROWS = ROWS_BY_SIGHT.values.flatMap { it }

    /** Arten, die der Modus des Auftrags liefert (`RunFiles.mode`). */
    val ARTS = setOf("neu", "spec", "korrektur")

    fun sightOf(row: Int) = ROWS_BY_SIGHT.entries.first { row in it.value }.key
}
