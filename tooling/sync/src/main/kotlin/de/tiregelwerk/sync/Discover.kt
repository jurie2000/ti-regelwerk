package de.tiregelwerk.sync

import com.fasterxml.jackson.module.kotlin.readValue
import java.io.IOException
import java.net.URI
import java.nio.file.Path

/** Einstiegsseite aus `rules/discover.yaml`. */
data class EntryPage(
    val url: String,
    val art: String,
)

data class DiscoverRules(
    val entryPages: List<EntryPage>,
)

/** Ein mögliches Dokument im Katalog. `version` ist nur gesetzt, wenn es zu den Hinweisen passte und aufgelöst wurde. */
data class CatalogEntry(
    val title: String,
    val url: String,
    val docType: String,
    val version: String?,
    val foundOn: String,
)

/**
 * `discover`: baut den Katalog möglicher Dokumente aus den Einstiegsseiten.
 * Es werden nur Links auf erlaubte Hosts übernommen (Allowlist des [fetcher]). Die Version wird nur für Dokumente
 * aufgelöst, deren Name oder Titel einen der [hints] enthält; sonst bleibt sie leer und die URL ist die Dokumentseite.
 */
class Discoverer(
    private val fetcher: Fetcher = Fetcher(),
) {
    private val _skippedLinks = mutableListOf<String>()

    /** Syntaktisch ungültige Links des letzten [discover]-Aufrufs (`<href> auf <Seite>`), damit sie sichtbar bleiben. */
    val skippedLinks: List<String> get() = _skippedLinks

    fun discover(
        entryPages: List<EntryPage>,
        hints: List<String>,
    ): List<CatalogEntry> {
        _skippedLinks.clear()
        entryPages.forEach { fetcher.requireAllowed(URI.create(it.url), "Einstiegsseite") }
        val found = linkedMapOf<String, CatalogEntry>()
        for (entry in entryPages) {
            val page = fetcher.fetch(URI.create(entry.url), "Einstiegsseite")
            for (doc in documentLinks(page)) {
                found.putIfAbsent(doc.url, doc.copy(foundOn = entry.url))
            }
        }
        val needles = hints.map { it.lowercase() }.filter { it.isNotBlank() }
        return found.values.map { doc ->
            if (needles.any { doc.title.lowercase().contains(it) || doc.url.lowercase().contains(it) }) resolveVersion(doc) else doc
        }
    }

    /** Dokumentseiten `/docs/<Typ>/<Typ>_<Name>/` im Inhalt (ohne Navigation, Seitenleiste, Kopf, Fuß). */
    private fun documentLinks(page: Page): List<CatalogEntry> =
        LINK
            .findAll(CONTENT_NOISE.replace(page.text(), ""))
            .mapNotNull { m ->
                val uri = resolveOrNull(page, m.groupValues[1]) ?: return@mapNotNull null
                // mailto:, javascript: u. ä. sind opake URIs ohne Pfad
                val uriPath = uri.path ?: return@mapNotNull null
                val path = DOC_PATH.matchEntire(uriPath) ?: return@mapNotNull null
                if (!fetcher.isAllowed(uri)) return@mapNotNull null
                val title = TAGS.replace(m.groupValues[2], "").trim().ifEmpty { path.groupValues[2] }
                CatalogEntry(title, uri.withoutQuery(), path.groupValues[1], null, "")
            }.toList()

    /** Höchste Version aus den Links `<Name>_V<x.y.z>/` der Dokumentseite; ohne Treffer oder bei Fehler unverändert. */
    private fun resolveVersion(doc: CatalogEntry): CatalogEntry {
        val page = runCatching { fetcher.fetch(URI.create(doc.url), "Dokumentseite ${doc.title}") }.getOrNull() ?: return doc
        val name = DOC_PATH.matchEntire(URI.create(doc.url).path)?.groupValues?.get(2) ?: return doc
        val versioned = Regex("""href="([^"]*/${Regex.escape(name)}_V(\d+\.\d+\.\d+(?:-\d+)?)/?)"""")
        val best =
            versioned
                .findAll(page.text())
                .mapNotNull { m -> resolveOrNull(page, m.groupValues[1])?.let { it to m.groupValues[2] } }
                .filter { (uri, _) -> fetcher.isAllowed(uri) }
                .maxWithOrNull(compareBy(VersionOrder) { it.second }) ?: return doc
        return doc.copy(url = best.first.withoutQuery(), version = best.second)
    }

    /** `null`, wenn [href] syntaktisch ungültig ist (z. B. Leerzeichen); der Link wird in [skippedLinks] vermerkt. */
    private fun resolveOrNull(
        page: Page,
        href: String,
    ): URI? =
        try {
            page.finalUri.resolve(href.trim())
        } catch (_: IllegalArgumentException) {
            _skippedLinks += "${href.trim()} auf ${page.finalUri}"
            null
        }

    private fun URI.withoutQuery() = URI(scheme, authority, path, null, null).toString()

    private object VersionOrder : Comparator<String> {
        override fun compare(
            a: String,
            b: String,
        ): Int {
            val x = a.split('.', '-').map { it.toInt() }
            val y = b.split('.', '-').map { it.toInt() }
            for (i in 0 until maxOf(x.size, y.size)) {
                val c = (x.getOrNull(i) ?: 0).compareTo(y.getOrNull(i) ?: 0)
                if (c != 0) return c
            }
            return 0
        }
    }

    private companion object {
        val LINK = Regex("""<a\s[^>]*?href="([^"]*)"[^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val TAGS = Regex("""<[^>]+>""")
        val DOC_PATH = Regex("""/docs/([A-Za-z]+)/(\1_[^/]+)/?""")
        val CONTENT_NOISE =
            Regex("""<(nav|aside|header|footer|script|style)\b.*?</\1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    }
}

/** Prüft URLs gegen den Katalog (für `scope`, P-004): nur Katalog-URLs, außer sie stehen wörtlich im Auftrag. */
object Catalog {
    fun requireListed(
        url: String,
        entries: List<CatalogEntry>,
        auftrag: String = "",
    ) {
        fun norm(u: String) = u.trimEnd('/').lowercase()
        val listed = entries.any { norm(it.url) == norm(url) } || (auftrag.isNotEmpty() && auftrag.contains(url))
        require(listed) { "URL nicht im Katalog und nicht im Auftrag: $url" }
    }
}

/** Liest `runs/<id>/triage.yaml` (`keywords`, `sourceHints`) und die Regeln, schreibt `runs/<id>/catalog.yaml`. */
object Discover {
    fun run(
        root: Path,
        runId: String,
        discoverer: Discoverer = Discoverer(),
        rulesFile: Path = root.resolve("rules/discover.yaml"),
    ): List<CatalogEntry> {
        val dir = RunFiles.runDir(root, runId)
        val triage = RunFiles.yaml.readValue<Map<String, Any?>>(dir.resolve("triage.yaml").toFile())
        val hints = listOf("sourceHints", "keywords").flatMap { key -> (triage[key] as? List<*>).orEmpty().map { it.toString() } }
        val rules =
            try {
                RunFiles.yaml.readValue<DiscoverRules>(rulesFile.toFile())
            } catch (e: IOException) {
                throw IOException("rules/discover.yaml nicht lesbar: ${e.message}", e)
            }
        val entries = discoverer.discover(rules.entryPages, hints)
        RunFiles.writeYaml(dir.resolve("catalog.yaml"), mapOf("entries" to entries))
        return entries
    }
}
