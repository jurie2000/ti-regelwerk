package de.tiregelwerk.sync

/** Lesbare Ausgabe von `check-updates`. Alles aus abgerufenen Seiten steht entschärft in Code-Spans. */
internal object UpdateText {
    val MARKER = Regex("""(?m)^<!-- fund:([0-9a-f]{64}) -->\r?$""")

    /** GitHub nimmt höchstens 65536 Zeichen je Issue-Text oder Kommentar. */
    private const val MAX_ISSUE = 60_000
    private const val MAX_VALUE = 300

    private val HEADINGS =
        linkedMapOf(
            "neue-version" to "Neue Version",
            "geändert" to "Geändert",
            "neues-dokument" to "Neues Dokument",
            "entfallen" to "Entfallen (nichts löschen, nur prüfen)",
            "unklar" to "Unklar",
        )

    /**
     * Fremdtext als Code-Span: darin wirken weder Erwähnungen noch Links, HTML oder Markdown. Backticks und
     * Zeilenumbrüche würden den Span beenden und werden ersetzt.
     */
    fun code(value: String): String {
        val clean =
            value
                .replace(Regex("""[\p{Cntrl}\p{Cf}\p{Zl}\p{Zp}\s]+"""), " ")
                .replace('`', '\'')
                .trim()
                .take(MAX_VALUE)
        return "`${clean.ifEmpty { "-" }}`"
    }

    private fun line(f: Finding): String =
        buildString {
            append("- ${code(f.title)} ${code(f.url)}")
            if (f.oldVersion != null || f.version != null) {
                append(", Version ${code(f.oldVersion.orEmpty())} -> ${code(f.version.orEmpty())}")
            }
            f.note?.let { append(", ${code(it)}") }
        }

    fun summary(report: UpdateReport): String =
        buildString {
            appendLine(report.headline())
            if (report.baselineCreated) {
                appendLine()
                appendLine(
                    "Es gab keinen Vergleichsstand. Neue und entfallene Dokumente werden erst gemeldet, wenn " +
                        "`${CheckUpdates.BASELINE}` per PR eingecheckt ist.",
                )
            }
            HEADINGS.forEach { (type, heading) ->
                val findings = report.findings.filter { it.type == type }
                if (findings.isNotEmpty()) {
                    appendLine("\n## $heading (${findings.size})\n")
                    findings.forEach { appendLine(line(it)) }
                }
            }
            if (report.skippedLinks.isNotEmpty()) {
                appendLine("\n## Übersprungene ungültige Links (${report.skippedLinks.size})\n")
                report.skippedLinks.forEach { appendLine("- ${code(it)}") }
            }
        }

    /**
     * Text für Issue oder Kommentar mit den Funden, deren Kennung nicht in [known] steht; `null`, wenn keiner bleibt.
     * Was nicht mehr in die Längengrenze passt, bekommt keine Kennung und kommt beim nächsten Lauf.
     */
    fun issue(
        findings: List<Finding>,
        known: Set<String>,
    ): String? {
        val fresh = findings.distinctBy { it.key }.filter { it.key !in known }
        if (fresh.isEmpty()) return null
        val text = StringBuilder("Funde von `check-updates`. Pflege-Lauf `spec-sync` von Hand anstoßen.\n")
        var written = 0
        for (finding in fresh.sortedBy { HEADINGS.keys.indexOf(it.type) }) {
            val block = "\n<!-- fund:${finding.key} -->\n**${HEADINGS.getValue(finding.type)}**\n${line(finding)}\n"
            if (text.length + block.length > MAX_ISSUE) break
            text.append(block)
            written++
        }
        if (written < fresh.size) text.append("\n${fresh.size - written} weitere Funde folgen beim nächsten Lauf.\n")
        return text.toString()
    }
}
