package de.tiregelwerk.sync.sections.umsetzung

import de.tiregelwerk.sync.verify.umsetzung.Locate

/** Eine Anforderung eines Dokuments (Eintrag in `requirements.yaml`): ID, Abschnittsnummer wie in `toc.yaml`, Titel der Kopfzeile. */
data class Requirement(
    val id: String,
    val section: String,
    val title: String,
)

/** Findet die Anforderungs-Kopfzeilen `<ID> - <Titel>` in Abschnittstexten (HTML und PDF gleich); Verweise im Fließtext zählen nicht. */
object Requirements {
    fun of(section: Section): List<Requirement> =
        Locate.REQ_HEADING
            .findAll(section.text)
            .map { Requirement(it.groupValues[1], section.number, it.groupValues[2].trim()) }
            .toList()

    /** Ab so vielen Wörtern Text ohne Anforderung zählt ein Abschnitt für die Abdeckung; kürzere Reste sind Überleitungen. */
    const val MIN_FREE_WORDS = 10
    private val WORD = Regex("""\p{L}{2,}""")

    /**
     * Wörter außerhalb der Anforderungsblöcke. Ein Block reicht von der Kopfzeile bis [Locate.REQ_END],
     * ohne Endmarke bis zur nächsten Kopfzeile bzw. zum Textende (wie [Locate.requirement]).
     */
    fun freeWords(text: String): Int {
        val headings = Locate.REQ_HEADING.findAll(text).toList()
        var free = 0
        var from = 0
        headings.forEachIndexed { i, h ->
            free += WORD.findAll(text.substring(from, maxOf(from, h.range.first))).count()
            val next = headings.getOrNull(i + 1)?.range?.first ?: text.length
            val end = text.indexOf(Locate.REQ_END, h.range.last + 1)
            from = if (end in 0 until next) end + Locate.REQ_END.length else next
        }
        return free + WORD.findAll(text.substring(minOf(from, text.length))).count()
    }
}
