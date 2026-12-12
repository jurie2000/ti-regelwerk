package de.tiregelwerk.sync.verify.umsetzung

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.convertValue
import com.fasterxml.jackson.module.kotlin.readValue
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.sections.umsetzung.Requirements
import de.tiregelwerk.sync.sections.umsetzung.Toc
import de.tiregelwerk.sync.sections.umsetzung.TocEntry
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourceResult
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** Fakt-Kandidat aus `candidates.yaml` (Abschnitt 6.2); nur die Felder, die `locate` braucht. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class Candidate(
    val id: String,
    val source: String,
    val section: String,
    val quote: String,
    val statement: String? = null,
)

/** Genaue Fundstelle eines Prüfzitats (wird später am Fakt gespeichert, Abschnitt 6.4). */
data class Locator(
    val section: String,
    val page: Int? = null,
    val anchor: String? = null,
    val requirement: String? = null,
    val keyword: String? = null,
    val link: String? = null,
)

/**
 * Ergebnis je Kandidat in `located.yaml`: `gefunden` mit [locator] oder `nicht_auffindbar` mit [reason].
 * [confidence] leitet `locate` ab (`hoch` nur bei `gefunden` mit Anforderung und Schlüsselwort, sonst `mittel`);
 * [warnings] ist `null`, wenn es keine gibt.
 */
data class LocateResult(
    val candidate: String,
    val status: String,
    val reason: String? = null,
    val locator: Locator? = null,
    val confidence: String? = null,
    val warnings: List<String>? = null,
)

/** `locate`: findet das Prüfzitat im zitierten Abschnitt und baut die Fundstelle. */
object Locate {
    private val CANDIDATE_ID = Regex("K-[0-9]{3,6}")
    private val REQ_ANY = Regex("""\b${Requirements.REQ}\b""")
    private val KEYWORD = Regex("""\b(DARF NICHT|DÜRFEN NICHT|SOLL NICHT|SOLLEN NICHT|MUSS|MÜSSEN|SOLL|SOLLEN|KANN|KÖNNEN)\b""")
    internal const val WARN_REPEATED = "Zitat mehrfach im Abschnitt"
    internal const val WARN_KEYWORDS = "mehrere Schlüsselwörter im Satz"

    /** Warnungen zur Fundstelle; sie senken `confidence` auf `mittel`. */
    val POSITION_WARNINGS = listOf(WARN_REPEATED, WARN_KEYWORDS)
    private val MULTI_STATEMENT = Regex(""";|\bsowie\b""", RegexOption.IGNORE_CASE)
    private val CANONICAL =
        mapOf(
            "DÜRFEN NICHT" to "DARF NICHT",
            "SOLLEN NICHT" to "SOLL NICHT",
            "MÜSSEN" to "MUSS",
            "SOLLEN" to "SOLL",
            "KÖNNEN" to "KANN",
        )

    /** Position `[start, end)` des Zitats im Original [text]; tolerant bei Leerzeichen, Groß-/Kleinschreibung, Silbentrennung. */
    fun find(
        text: String,
        quote: String,
    ): IntRange? {
        for (dropHyphens in listOf(false, true)) {
            val t = Normalized(text, dropHyphens)
            val q = Normalized(quote, dropHyphens).text.trim()
            if (q.isEmpty()) return null
            val i = t.text.indexOf(q)
            if (i >= 0) return t.map[i] until (t.map[i + q.length - 1] + 1)
        }
        return null
    }

    /** Erster Treffer wie [find] und ob das Zitat in einer der Normalisierungen noch ein zweites Mal vorkommt. */
    private fun hits(
        text: String,
        quote: String,
    ): Pair<IntRange?, Boolean> {
        var first: IntRange? = null
        var repeated = false
        for (dropHyphens in listOf(false, true)) {
            val t = Normalized(text, dropHyphens)
            val q = Normalized(quote, dropHyphens).text.trim()
            if (q.isEmpty()) return null to false
            val i = t.text.indexOf(q)
            if (i < 0) continue
            if (first == null) first = t.map[i] until (t.map[i + q.length - 1] + 1)
            if (t.text.indexOf(q, i + q.length) >= 0) repeated = true
        }
        return first to repeated
    }

    /** Kommt das Zitat mehr als einmal im [text] vor? Gleiche Normalisierung wie [find], beide Fassungen. */
    internal fun repeated(
        text: String,
        quote: String,
    ): Boolean = hits(text, quote).second

    private class Normalized(
        raw: String,
        dropHyphens: Boolean,
    ) {
        val text: String
        val map: IntArray

        init {
            val out = StringBuilder()
            val idx = ArrayList<Int>()

            fun emit(
                c: Char,
                at: Int,
            ) {
                out.append(c)
                idx += at
            }
            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                when {
                    c == '­' -> {}
                    c.isWhitespace() || c == ' ' -> if (out.isNotEmpty() && out.last() != ' ') emit(' ', i)
                    c == '-' && hyphenation(raw, i, out) -> i = skipSpaces(raw, i + 1) - 1
                    c == '-' || c in "–—‒" -> if (!dropHyphens) emit('-', i)
                    c in "„“”‟«»" -> emit('"', i)
                    c in "‘’‚" -> emit('\'', i)
                    else -> emit(c.lowercaseChar(), i)
                }
                i++
            }
            text = out.toString()
            map = idx.toIntArray()
        }

        /** Trennstrich am Zeilenende: Buchstabe davor, Zeilenumbruch, Kleinbuchstabe danach. */
        private fun hyphenation(
            raw: String,
            i: Int,
            out: StringBuilder,
        ): Boolean {
            val j = skipSpaces(raw, i + 1)
            return out.isNotEmpty() &&
                out.last().isLetter() &&
                j < raw.length &&
                raw[j].isLowerCase() &&
                raw.substring(i + 1, j).contains('\n')
        }

        private fun skipSpaces(
            raw: String,
            from: Int,
        ): Int {
            var j = from
            while (j < raw.length && (raw[j].isWhitespace() || raw[j] == ' ')) j++
            return j
        }
    }

    /**
     * Anforderung zum Zitat: die letzte Kopfzeile `ID - Titel` davor, außer ihr Block ist vor dem Zitat mit [Requirements.REQ_END]
     * geschlossen (dann `null`, Text ohne Anforderung). Ohne Kopfzeile davor jede ID davor.
     */
    fun requirement(
        text: String,
        range: IntRange,
    ): String? {
        val before = text.substring(0, range.last + 1)
        val heading = Requirements.REQ_HEADING.findAll(before).lastOrNull() ?: return REQ_ANY.findAll(before).lastOrNull()?.value
        val end = text.indexOf(Requirements.REQ_END, heading.range.last + 1)
        return if (end in 0 until range.first) null else heading.groupValues[1]
    }

    /** Erstes Schlüsselwort im Satz (bzw. in den Sätzen), die das Zitat enthalten; `null` ohne Treffer. */
    fun keyword(
        text: String,
        range: IntRange,
    ): String? {
        val sentence = text.substring(sentenceStart(text, range.first), sentenceEnd(text, range.last + 1))
        val found = KEYWORD.find(sentence)?.value ?: return null
        return CANONICAL[found] ?: found
    }

    /** Verschiedene Schlüsselwörter (kanonisch) im Satz des Zitats; mehr als eines macht die Fundstelle unsicher. */
    internal fun keywords(
        text: String,
        range: IntRange,
    ): Set<String> {
        val sentence = text.substring(sentenceStart(text, range.first), sentenceEnd(text, range.last + 1))
        return KEYWORD.findAll(sentence).map { CANONICAL[it.value] ?: it.value }.toSet()
    }

    private fun isTerminator(
        text: String,
        i: Int,
    ): Boolean {
        if (text[i] == '\n') return true
        if (text[i] !in ".!?" || i + 1 >= text.length || !text[i + 1].isWhitespace()) return false
        val word = text.substring(0, i).takeLastWhile { it.isLetter() }
        return text[i] != '.' || word.length > 3
    }

    private fun sentenceStart(
        text: String,
        from: Int,
    ): Int {
        var i = from - 1
        while (i >= 0 && !isTerminator(text, i)) i--
        return i + 1
    }

    private fun sentenceEnd(
        text: String,
        from: Int,
    ): Int {
        var i = from
        while (i < text.length && !isTerminator(text, i)) i++
        return minOf(i + 1, text.length)
    }

    /** `hoch` genau dann, wenn die Stelle gefunden ist und Anforderung und Schlüsselwort feststehen, sonst `mittel`. */
    internal fun confidence(locator: Locator?) = if (locator?.requirement != null && locator.keyword != null) "hoch" else "mittel"

    /** Warnungen zur Aussage; `null`, wenn keine. */
    internal fun warnings(statement: String?): List<String>? =
        if (statement != null && MULTI_STATEMENT.containsMatchIn(statement)) listOf("mehrere Aussagen?") else null

    /** Warnungen zur Fundstelle, die das Vertrauen senken; leer ohne Treffer oder ohne Auffälligkeit. */
    internal fun positionWarnings(
        text: String,
        quote: String,
    ): List<String> {
        val (range, repeated) = hits(text, quote)
        if (range == null) return emptyList()
        return listOfNotNull(WARN_REPEATED.takeIf { repeated }, WARN_KEYWORDS.takeIf { keywords(text, range).size > 1 })
    }

    /** Fundstelle für ein Zitat in einem Abschnitt; `null`, wenn das Zitat nicht vorkommt. */
    fun locator(
        entry: TocEntry,
        text: String,
        quote: String,
        sourceUrl: String,
    ): Locator? {
        val range = find(text, quote) ?: return null
        val requirement = requirement(text, range)
        val page = entry.pageStarts?.lastOrNull { it.offset <= range.first }?.page ?: entry.page
        val base = sourceUrl.substringBefore('#')
        val link =
            when {
                page != null -> "$base#page=$page"
                else -> (requirement ?: entry.anchor)?.let { "$base#$it" } ?: base
            }
        return Locator(entry.number, page, entry.anchor, requirement, keyword(text, range), link)
    }

    /**
     * `candidates.yaml` als Liste oder unter `candidates`. Die IDs stammen vom `extractor` und gehen in Meldungen an
     * die Hauptsitzung, darum nur `K-<Zahl>`; die Meldung wiederholt den Wert nicht.
     */
    internal fun readCandidates(file: Path): List<Candidate> {
        val tree = RunFiles.reading("candidates.yaml") { RunFiles.yaml.readTree(file.toFile()) }
        val list: JsonNode = if (tree.isArray) tree else requireNotNull(tree["candidates"]) { "candidates.yaml: Liste fehlt" }
        return list.mapIndexed { i, node ->
            val name = "candidates.yaml: Eintrag ${i + 1}"
            val candidate = RunFiles.reading(name) { RunFiles.yaml.convertValue<Candidate>(node) }
            require(CANDIDATE_ID.matches(candidate.id)) { "$name: id entspricht nicht ${CANDIDATE_ID.pattern}" }
            candidate
        }
    }

    /** Eintrag des Abschnitts in `text/<quelle>/toc.yaml`; `null`, wenn das Inhaltsverzeichnis oder der Eintrag fehlt. */
    private fun tocEntry(
        dir: Path,
        source: String,
        section: String,
    ): TocEntry? {
        val tocFile = dir.resolve("text/$source/toc.yaml")
        if (!Files.exists(tocFile)) return null
        return RunFiles.yaml
            .readValue<Toc>(tocFile.toFile())
            .sections
            .firstOrNull { it.number == section }
    }

    private fun sectionPath(
        dir: Path,
        source: String,
        entry: TocEntry,
    ): Path = dir.resolve("text/$source/${entry.file}")

    /**
     * Steht das Prüfzitat im Text des Abschnitts? `null`, wenn es nichts zu prüfen gibt: Der Text fehlt noch (`sections`
     * nicht gelaufen, Abschnitt nicht im Inhaltsverzeichnis, Datei fehlt) oder das Zitat ist leer. Dann prüft erst `locate`
     * bzw. die Pflichtfeld-Regeln.
     */
    fun quoteFound(
        dir: Path,
        source: String,
        section: String,
        quote: String,
    ): Boolean? {
        if (quote.isBlank() || !RunFiles.SOURCE_ID.matches(source)) return null
        val entry = tocEntry(dir, source, section) ?: return null
        if (!Toc.FILE.matches(entry.file)) return null
        val file = sectionPath(dir, source, entry)
        if (!Files.exists(file)) return null
        return find(Files.readString(file), quote) != null
    }

    /** Liest `candidates.yaml`, `sources.yaml` und `text/<quelle>/toc.yaml`; schreibt `located.yaml`. */
    fun run(
        root: Path,
        runId: String,
    ): List<LocateResult> {
        val dir = RunFiles.runDir(root, runId)
        val candidates = readCandidates(dir.resolve("candidates.yaml"))
        val sources = RunFiles.yaml.readValue<Map<String, List<SourceResult>>>(dir.resolve("sources.yaml").toFile())["sources"].orEmpty()
        val results = candidates.map { locate(dir, it, sources) }
        RunFiles.writeYaml(dir.resolve("located.yaml"), mapOf("results" to results))
        return results
    }

    private fun locate(
        dir: Path,
        c: Candidate,
        sources: List<SourceResult>,
    ): LocateResult {
        val warnings = warnings(c.statement)

        // Entscheidung: nicht auffindbar heißt `mittel` (nichts bestätigt), damit das Feld immer gesetzt ist.
        fun missing(reason: String) = LocateResult(c.id, "nicht_auffindbar", reason, confidence = "mittel", warnings = warnings)
        if (!RunFiles.SOURCE_ID.matches(c.source)) return missing("Ungültige Quellen-ID: ${c.source}")
        val source = sources.firstOrNull { it.id == c.source } ?: return missing("Quelle ${c.source} nicht in sources.yaml")
        if (!Files.exists(
                dir.resolve("text/${c.source}/toc.yaml"),
            )
        ) {
            return missing("Kein Inhaltsverzeichnis für ${c.source} (sections gelaufen?)")
        }
        val entry =
            tocEntry(dir, c.source, c.section)
                ?: return missing("Abschnitt ${c.section} nicht im Inhaltsverzeichnis von ${c.source}")
        if (!Toc.FILE.matches(entry.file)) throw IOException("Ungültiger Dateiname im Inhaltsverzeichnis: ${entry.file}")
        val text = Files.readString(sectionPath(dir, c.source, entry))
        val locator = locator(entry, text, c.quote, source.resolvedUrl) ?: return missing("Zitat nicht im Abschnitt ${c.section} gefunden")
        val position = positionWarnings(text, c.quote)
        val confidence = if (position.isEmpty()) confidence(locator) else "mittel"
        return LocateResult(
            c.id,
            "gefunden",
            locator = locator,
            confidence = confidence,
            warnings =
                (warnings.orEmpty() + position)
                    .ifEmpty {
                        null
                    },
        )
    }
}
