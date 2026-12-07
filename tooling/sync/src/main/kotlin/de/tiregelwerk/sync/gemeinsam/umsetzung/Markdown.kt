package de.tiregelwerk.sync.gemeinsam.umsetzung

/** Aufbereitung fremder Texte für Prüfbericht und PR-Text. */
internal object Markdown {
    private val WS = Regex("\\s+")

    fun norm(s: String?) = s.orEmpty().replace(WS, " ").trim()

    fun cell(s: String?) = norm(s).replace("|", "\\|")

    private val MARKDOWN = Regex("[\\[\\]()<>!@`]")

    /** Freitext des LLM im Prüfbericht und PR-Text: Links, Bilder, HTML und Erwähnungen werden zu reinem Text. */
    fun inline(s: String?) = cell(s).replace(MARKDOWN) { "\\" + it.value }
}
