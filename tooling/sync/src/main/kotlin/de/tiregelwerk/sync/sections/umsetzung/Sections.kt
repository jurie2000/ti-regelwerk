package de.tiregelwerk.sync.sections.umsetzung

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.module.kotlin.readValue
import de.tiregelwerk.sync.gemeinsam.umsetzung.Fetcher
import de.tiregelwerk.sync.gemeinsam.umsetzung.Page
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourceResult
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourcesCheck
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourcesChecker
import org.apache.pdfbox.Loader
import org.apache.pdfbox.text.PDFTextStripper
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/** Ab Zeichen [offset] im Abschnittstext beginnt PDF-Seite [page]. */
data class PageStart(
    val page: Int,
    val offset: Int,
)

/** Ein Abschnitt eines Dokuments: Nummer wie `4.2.1`, Titel, reiner Text; Anker (HTML) bzw. Startseite und Seitenanfänge (PDF). */
data class Section(
    val number: String,
    val title: String,
    val text: String,
    val anchor: String? = null,
    val page: Int? = null,
    val pageStarts: List<PageStart>? = null,
)

/** Eintrag im Inhaltsverzeichnis `toc.yaml`; `file` ist der Dateiname des Abschnitts unter `text/<quelle>/`. */
data class TocEntry(
    val number: String,
    val title: String,
    val chars: Int,
    val file: String,
    val anchor: String? = null,
    val page: Int? = null,
    val pageStarts: List<PageStart>? = null,
    /** Zahl der Anforderungs-Kopfzeilen im Abschnitt; nur gesetzt, wenn > 0. */
    val requirements: Int? = null,
    /** Grund, warum der Abschnitt in keinem Arbeitspaket liegt (Verzeichnis ohne Anforderung); sonst nicht gesetzt. */
    val skip: String? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class Toc(
    val sections: List<TocEntry>,
) {
    companion object {
        /** Zulässiger Dateiname eines Abschnittstexts. */
        val FILE = Regex("[A-Za-z0-9_.-]+\\.txt")
    }
}

/** Zerlegt Dokumente in Abschnitte nach Überschriften-Nummern. Abschnitte ohne eigenen Text entfallen. */
object Sectioner {
    private val HTML_HEADING = Regex("""^(\d+(?:\.\d+)*|Anhang [A-Z](?:\.\d+)*)\.?\s+(\S.*)$""")
    private val PDF_HEADING = Regex("""^(\d{1,2}(?:\.\d{1,2}){0,5})\s+([A-ZÄÖÜ0-9].{1,118})$""")
    private val DOT_LEADER = Regex("""\.{4,}|…""")

    /** Verzeichnisse und Literaturlisten tragen keine eigenen Fakten. Glossar und Abkürzungen bleiben: Definitionen können Fakten sein. */
    private val SKIP_TITLE =
        Regex(
            """^(Abbildungsverzeichnis|Tabellenverzeichnis|Referenzierte Dokumente|Literaturverzeichnis|Dokumentenhistorie)\b""",
            RegexOption.IGNORE_CASE,
        )

    /** Grund fürs Überspringen oder `null`; Abschnitte mit Anforderungen werden nie übersprungen. */
    fun skipReason(
        title: String,
        requirements: Int,
    ): String? = "Verzeichnis ohne Anforderungen".takeIf { requirements == 0 && SKIP_TITLE.containsMatchIn(title.trim()) }

    private val HEADING_TAGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
    private val BLOCK_TAGS =
        setOf(
            "p",
            "div",
            "li",
            "tr",
            "br",
            "table",
            "ul",
            "ol",
            "pre",
            "blockquote",
            "section",
            "dt",
            "dd",
        ) + HEADING_TAGS

    fun fromHtml(html: String): List<Section> {
        val doc = Jsoup.parse(html)
        doc.select("nav, header, footer, aside, script, style").remove()
        val sections = mutableListOf<Section>()
        var current: Triple<String, String, String?>? = null
        val text = StringBuilder()
        var inHeading = false

        fun close() {
            current?.let { (number, title, anchor) -> sections += Section(number, title, clean(text.toString()), anchor) }
            text.setLength(0)
        }
        NodeTraversor.traverse(
            object : NodeVisitor {
                override fun head(
                    node: Node,
                    depth: Int,
                ) {
                    if (node is Element && node.normalName() in HEADING_TAGS) {
                        val m = HTML_HEADING.matchEntire(node.text().trim())
                        if (m != null) {
                            close()
                            current = Triple(m.groupValues[1], m.groupValues[2].trim(), node.id().ifEmpty { null })
                            inHeading = true
                        }
                    } else if (node is TextNode && !inHeading && current != null) {
                        text.append(node.wholeText)
                    }
                }

                override fun tail(
                    node: Node,
                    depth: Int,
                ) {
                    if (node !is Element) return
                    if (node.normalName() in HEADING_TAGS) inHeading = false
                    if (node.normalName() in BLOCK_TAGS) {
                        text.append('\n')
                    } else if (node.normalName() in setOf("td", "th")) {
                        text.append(' ')
                    }
                }
            },
            doc.body(),
        )
        close()
        return sections.filter { it.text.isNotEmpty() }
    }

    fun fromPdf(bytes: ByteArray): List<Section> {
        val sections = mutableListOf<Section>()
        val seen = mutableSetOf<String>()
        var head: Triple<String, String, Int>? = null
        val pages = sortedMapOf<Int, StringBuilder>()

        fun close() {
            head?.let { (number, title, startPage) ->
                val text = StringBuilder()
                val starts = mutableListOf<PageStart>()
                pages.forEach { (page, raw) ->
                    val chunk = clean(raw.toString())
                    if (chunk.isNotEmpty()) {
                        if (text.isNotEmpty()) text.append('\n')
                        starts += PageStart(page, text.length)
                        text.append(chunk)
                    }
                }
                sections += Section(number, title, text.toString(), page = startPage, pageStarts = starts)
            }
            pages.clear()
        }
        Loader.loadPDF(bytes).use { pdf ->
            val stripper = PDFTextStripper()
            for (page in 1..pdf.numberOfPages) {
                stripper.startPage = page
                stripper.endPage = page
                for (raw in stripper.getText(pdf).lines()) {
                    val line = raw.trim()
                    val m = PDF_HEADING.matchEntire(line)
                    if (m != null && !DOT_LEADER.containsMatchIn(line) && !line.endsWith(".") && seen.add(m.groupValues[1])) {
                        close()
                        head = Triple(m.groupValues[1], m.groupValues[2].trim(), page)
                    } else if (head != null) {
                        pages.getOrPut(page) { StringBuilder() }.append(line).append('\n')
                    }
                }
            }
        }
        close()
        return sections.filter { it.text.isNotEmpty() }
    }

    private fun clean(raw: String) =
        raw
            .lines()
            .map { it.replace(' ', ' ').replace(Regex("""[ \t]+"""), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
}

/** `sections`: `runs/<id>/sources.yaml` → `text/<quelle>/<abschnitt>.txt` + `toc.yaml`. */
object SectionsRunner {
    private val CHANGED = setOf("neu", "geändert")

    /** Status der Quellen, die zerlegt werden. `korrektur` liest auch unveränderte: Der Fehler liegt dann in `data/`. */
    fun processed(mode: String?): Set<String> = if (mode == "korrektur") CHANGED + "unverändert" else CHANGED

    /** Liefert je verarbeiteter Quelle die Zahl der Abschnitte. Quellen mit anderem Status werden übersprungen. */
    fun run(
        root: Path,
        runId: String,
        fetcher: Fetcher = Fetcher(),
    ): Map<String, Int> {
        val dir = RunFiles.runDir(root, runId)
        val sources = RunFiles.yaml.readValue<Map<String, List<SourceResult>>>(dir.resolve("sources.yaml").toFile())["sources"].orEmpty()
        sources.forEach { require(RunFiles.SOURCE_ID.matches(it.id)) { "Ungültige Quellen-ID: ${it.id}" } }
        val scope = dir.resolve("scope.yaml")
        val mode = if (Files.exists(scope)) RunFiles.yaml.readTree(scope.toFile())["mode"]?.asText() else null
        val processed = processed(mode)
        return sources.filter { it.status in processed }.associate { it.id to write(dir, it, fetcher) }
    }

    /**
     * Die von `sources-check` geladene Quelle aus `raw/`, damit zerlegt wird, was gehasht wurde. Nur wenn die Datei fehlt
     * (früherer Lauf), wird abgerufen. Weicht der Hash von `sources.yaml` ab, ist die Datei nicht die geprüfte Quelle.
     */
    private fun load(
        dir: Path,
        source: SourceResult,
        fetcher: Fetcher,
    ): Page {
        val uri = URI.create(source.resolvedUrl)
        for ((html, type) in listOf(true to "text/html", false to "application/pdf")) {
            val file = dir.resolve(SourcesCheck.RAW).resolve(SourcesChecker.rawName(source.id, html))
            // Ohne Hash in sources.yaml lässt sich raw nicht prüfen: dann wie früher abrufen.
            if (source.sha256 == null || !Files.exists(file)) continue
            val body = Files.readAllBytes(file)
            if (SourcesChecker.hashOf(body, html) != source.sha256) {
                throw IOException("Quelle ${source.id}: raw/${file.fileName} passt nicht zum Hash in sources.yaml (fetch erneut ausführen)")
            }
            return Page(uri, body, type)
        }
        return fetcher.fetch(uri, "Quelle ${source.id}")
    }

    private fun write(
        dir: Path,
        source: SourceResult,
        fetcher: Fetcher,
    ): Int {
        val page = load(dir, source, fetcher)
        val sections =
            when {
                page.isHtml -> Sectioner.fromHtml(page.text())
                page.isPdf -> Sectioner.fromPdf(page.body)
                else -> throw IOException("Quelle ${source.id}: weder HTML noch PDF (${page.contentType})")
            }
        require(sections.isNotEmpty()) { "Quelle ${source.id}: keine nummerierten Abschnitte gefunden" }
        val out = dir.resolve("text/${source.id}")
        out.toFile().deleteRecursively()
        Files.createDirectories(out)
        val used = mutableMapOf<String, Int>()
        val requirements = mutableListOf<Requirement>()
        val toc =
            sections.map { s ->
                val found = Requirements.of(s).also { requirements += it }
                val base = s.number.replace(' ', '_')
                val file = used.merge(base, 1, Int::plus).let { n -> if (n == 1) "$base.txt" else "$base-$n.txt" }
                Files.writeString(out.resolve(file), s.text + "\n")
                TocEntry(
                    s.number,
                    s.title,
                    s.text.length,
                    file,
                    s.anchor,
                    s.page,
                    s.pageStarts,
                    found.size.takeIf { it > 0 },
                    Sectioner.skipReason(s.title, found.size),
                )
            }
        RunFiles.writeYaml(out.resolve("toc.yaml"), mapOf("source" to source.id, "version" to source.newVersion, "sections" to toc))
        RunFiles.writeYaml(
            out.resolve("requirements.yaml"),
            mapOf("source" to source.id, "version" to source.newVersion, "requirements" to requirements),
        )
        val meta =
            if (page.isHtml) {
                DocMeta.fromHtml(page.text(), source.id, source.newVersion, source.resolvedUrl)
            } else {
                DocMeta(source.id, source.newVersion, source.resolvedUrl, null, null, emptyList())
            }
        RunFiles.writeYaml(out.resolve("meta.yaml"), meta)
        return toc.size
    }
}
