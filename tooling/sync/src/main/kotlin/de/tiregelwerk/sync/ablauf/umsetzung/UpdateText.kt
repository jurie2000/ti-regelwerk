package de.tiregelwerk.sync.ablauf.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.reading
import java.nio.file.Path
import kotlin.io.path.readText

/** Schon gemeldete Fund-Kennungen: aus allen Issues und nur aus den offenen. */
internal data class KnownKeys(
    val all: Set<String> = emptySet(),
    val open: Set<String> = emptySet(),
) {
    /** `unklar` gilt nur als gemeldet, solange das Issue offen ist; sonst bliebe ein neuer Ausfall unbemerkt. */
    operator fun contains(finding: Finding) = finding.key in if (finding.type == FindingType.UNCLEAR) open else all
}

/** Lesbare Ausgabe von `check-updates`. Alles aus abgerufenen Seiten steht entschärft in Code-Spans. */
internal object UpdateText {
    val MARKER = Regex("""(?m)^<!-- fund:([0-9a-f]{64}) -->\r?$""")
    private val BOT_LOGINS = setOf("github-actions", "app/github-actions")

    /** GitHub nimmt höchstens 65536 Zeichen je Issue-Text oder Kommentar. */
    private const val MAX_ISSUE_CHARS = 60_000
    private const val MAX_VALUE_CHARS = 300

    /**
     * Fund-Kennungen aus der Ausgabe von `gh issue list --json state,author,body,comments`. Es zählen nur Texte des
     * Workflows selbst, sonst könnte jeder mit einem Kommentar Meldungen unterdrücken.
     */
    fun knownKeys(file: Path): KnownKeys {
        val issues = reading(file) { RunFiles.json.readTree(file.readText()) }
        require(issues.isArray) { "$file: JSON-Liste von Issues erwartet" }
        val all = mutableSetOf<String>()
        val open = mutableSetOf<String>()
        issues.forEach { issue ->
            val keys =
                (listOf(issue) + issue["comments"]?.toList().orEmpty())
                    .filter { it.path("author").path("login").asText() in BOT_LOGINS }
                    .flatMap { entry -> MARKER.findAll(entry.path("body").asText()).map { it.groupValues[1] } }
            all += keys
            if (issue.path("state").asText() == "OPEN") open += keys
        }
        return KnownKeys(all, open)
    }

    /**
     * Fremdtext als Code-Span: darin wirken weder Erwähnungen noch Links, HTML oder Markdown. Backticks und
     * Zeilenumbrüche würden den Span beenden und werden ersetzt.
     */
    fun codeSpan(value: String): String {
        val clean =
            value
                .replace(Regex("""[\p{Cntrl}\p{Cf}\p{Zl}\p{Zp}\s]+"""), " ")
                .replace('`', '\'')
                .trim()
                .take(MAX_VALUE_CHARS)
        return "`${clean.ifEmpty { "-" }}`"
    }

    private fun findingLine(f: Finding): String =
        buildString {
            append("- ${codeSpan(f.title)} ${codeSpan(f.url)}")
            if (f.oldVersion != null || f.version != null) {
                append(", Version ${codeSpan(f.oldVersion.orEmpty())} -> ${codeSpan(f.version.orEmpty())}")
            }
            f.note?.let { append(", ${codeSpan(it)}") }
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
            FindingType.entries.forEach { type ->
                val findings = report.findings.filter { it.type == type }
                if (findings.isNotEmpty()) {
                    appendLine("\n## ${type.heading} (${findings.size})\n")
                    findings.forEach { appendLine(findingLine(it)) }
                }
            }
            if (report.skippedLinks.isNotEmpty()) {
                appendLine("\n## Übersprungene ungültige Links (${report.skippedLinks.size})\n")
                report.skippedLinks.forEach { appendLine("- ${codeSpan(it)}") }
            }
        }

    /**
     * Text für Issue oder Kommentar mit den Funden, die nach [known] noch nicht gemeldet sind; `null`, wenn keiner
     * bleibt. Was nicht mehr in die Längengrenze passt, bekommt keine Kennung und kommt beim nächsten Lauf.
     */
    fun issue(
        findings: List<Finding>,
        known: KnownKeys,
    ): String? {
        val fresh = findings.distinctBy { it.key }.filter { it !in known }
        if (fresh.isEmpty()) return null
        val text = StringBuilder("Funde von `check-updates`. Pflege-Lauf `spec-sync` von Hand anstoßen.\n")
        var written = 0
        for (finding in fresh.sortedBy { it.type }) {
            val block = "\n<!-- fund:${finding.key} -->\n**${finding.type.heading}**\n${findingLine(finding)}\n"
            if (text.length + block.length > MAX_ISSUE_CHARS) break
            text.append(block)
            written++
        }
        if (written < fresh.size) text.append("\n${fresh.size - written} weitere Funde folgen beim nächsten Lauf.\n")
        return text.toString()
    }
}
