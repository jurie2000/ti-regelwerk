package de.tiregelwerk.sync.sections.umsetzung

/** Eine Anforderung eines Dokuments (Eintrag in `requirements.yaml`): ID, Abschnittsnummer wie in `toc.yaml`, Titel der Kopfzeile. */
data class Requirement(
    val id: String,
    val section: String,
    val title: String,
)

/** Findet die Anforderungs-Kopfzeilen `<ID> - <Titel>` in Abschnittstexten (HTML und PDF gleich); Verweise im Fließtext zählen nicht. */
object Requirements {
    internal const val REQ = """(?:[A-Z]+\d?-)?A_\d+(?:-\d+)?"""

    /** Kopfzeile einer Anforderung `<ID> - <Titel>` (Gruppe 1 = ID, Gruppe 2 = Titel); einzige Definition, auch für `requirements.yaml`. */
    internal val REQ_HEADING = Regex("""(?m)^\s*(?:\[=>]\s*)?($REQ)\s+[-–]\s+(\S.*)$""")

    /** Endmarke eines Anforderungsblocks; Text danach gehört zu keiner Anforderung. */
    internal const val REQ_END = "[<=]"

    private val SUFFIX = Regex("""-\d{2}$""")

    /** Andere IDs derselben Anforderung (`A_1` und `A_1-02` sind Fassungen voneinander), sortiert; leer ohne Fassung. */
    fun variants(
        ids: Collection<String>,
        id: String,
    ): List<String> = ids.filter { it != id && it.replace(SUFFIX, "") == id.replace(SUFFIX, "") }.distinct().sorted()

    /** `id` steht in `text` als ganze ID, nicht als Teil einer längeren (`A_1` in `A_1-02`, `A_1-02` in `A_1-020`). */
    fun mentions(
        text: String,
        id: String,
    ) = Regex("""(?<![\w-])${Regex.escape(id)}(?![\w]|-\d)""").containsMatchIn(text)

    fun of(section: Section): List<Requirement> =
        REQ_HEADING
            .findAll(section.text)
            .map { Requirement(it.groupValues[1], section.number, it.groupValues[2].trim()) }
            .toList()

    /**
     * Textblock je Anforderung (Kopfzeile bis [REQ_END], ohne Endmarke bis zur nächsten Kopfzeile), in Dokumentreihenfolge.
     * Kommt eine ID mehrfach vor, stehen ihre Blöcke hintereinander.
     */
    fun blocks(text: String): Map<String, String> {
        val headings = REQ_HEADING.findAll(text).toList()
        val blocks = LinkedHashMap<String, String>()
        headings.forEachIndexed { i, h ->
            val next = headings.getOrNull(i + 1)?.range?.first ?: text.length
            val end = text.indexOf(REQ_END, h.range.last + 1)
            val block = text.substring(h.range.first, if (end in 0 until next) end else next)
            blocks.merge(h.groupValues[1], block) { a, b -> "$a\n$b" }
        }
        return blocks
    }

    /** Ab so vielen Wörtern Text ohne Anforderung zählt ein Abschnitt für die Abdeckung; kürzere Reste sind Überleitungen. */
    const val MIN_FREE_WORDS = 10
    private val WORD = Regex("""\p{L}{2,}""")

    /**
     * Wörter außerhalb der Anforderungsblöcke. Ein Block reicht von der Kopfzeile bis [REQ_END],
     * ohne Endmarke bis zur nächsten Kopfzeile bzw. zum Textende (wie `locate`).
     */
    fun freeWords(text: String): Int {
        val headings = REQ_HEADING.findAll(text).toList()
        var free = 0
        var from = 0
        headings.forEachIndexed { i, h ->
            free += WORD.findAll(text.substring(from, maxOf(from, h.range.first))).count()
            val next = headings.getOrNull(i + 1)?.range?.first ?: text.length
            val end = text.indexOf(REQ_END, h.range.last + 1)
            from = if (end in 0 until next) end + REQ_END.length else next
        }
        return free + WORD.findAll(text.substring(minOf(from, text.length))).count()
    }
}
