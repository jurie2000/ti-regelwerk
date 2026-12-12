package de.tiregelwerk.sync.discover.umsetzung

import com.fasterxml.jackson.module.kotlin.readValue
import de.tiregelwerk.sync.gemeinsam.umsetzung.Fetcher
import de.tiregelwerk.sync.gemeinsam.umsetzung.MODES
import de.tiregelwerk.sync.gemeinsam.umsetzung.Page
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.describe
import de.tiregelwerk.sync.gemeinsam.umsetzung.reading
import java.io.IOException
import java.net.URI
import java.nio.file.Path

/** Dokumenttyp der Release-Pakete und `art` ihrer Einstiegsseite. */
internal const val RELEASE_DOC_TYPE = "release"

/** Ab so vielen Katalogeinträgen gilt ein Stichwort mit Treffern bei mehr als der Hälfte als zu breit. */
private const val BROAD_MIN_ENTRIES = 10

internal const val DISCOVER_RULES = "rules/discover.yaml"

/** Einstiegsseite aus `rules/discover.yaml`. */
data class EntryPage(
    val url: String,
    val art: String,
)

data class DiscoverRules(
    val entryPages: List<EntryPage>,
)

internal fun readDiscoverRules(file: Path): DiscoverRules = reading(file) { RunFiles.yaml.readValue<DiscoverRules>(file.toFile()) }

/**
 * Ein mögliches Dokument im Katalog. [hit]: Titel oder URL enthält einen Hinweis aus `auftrag.yaml`; solche Einträge
 * muss die Auswahl aufnehmen oder begründet ausschließen. `version` ist nur bei Treffern gesetzt, wenn sie aufgelöst wurde.
 */
data class CatalogEntry(
    val title: String,
    val url: String,
    val docType: String,
    val version: String?,
    val foundOn: String,
    val hit: Boolean = false,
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

    /** Syntaktisch ungültige Links des letzten [discover]- oder [listed]-Aufrufs und der [latest]-Aufrufe danach (`<href> auf <Seite>`), damit sie sichtbar bleiben. */
    val skippedLinks: List<String> get() = _skippedLinks

    private val _unresolvedVersions = mutableListOf<String>()

    /** Treffer der Hinweise ohne Version aus dem letzten [discover]-Aufruf (`<Titel> (<URL>): <Ursache>`). */
    val unresolvedVersions: List<String> get() = _unresolvedVersions

    private val _broadHints = mutableListOf<String>()

    /** Stichworte des letzten [discover]-Aufrufs, die mehr als die Hälfte des Katalogs treffen und darum nichts eingrenzen. */
    val broadHints: List<String> get() = _broadHints

    fun discover(
        entryPages: List<EntryPage>,
        hints: List<String>,
    ): List<CatalogEntry> {
        _skippedLinks.clear()
        _unresolvedVersions.clear()
        _broadHints.clear()
        entryPages.forEach { fetcher.requireAllowed(URI.create(it.url), "Einstiegsseite") }
        val found = linkedMapOf<String, CatalogEntry>()
        for (entry in entryPages) {
            val page = fetcher.fetch(URI.create(entry.url), "Einstiegsseite")
            for (doc in documentLinks(page)) {
                found.putIfAbsent(doc.url, doc.copy(foundOn = entry.url))
            }
        }
        val needles = hints.map { it.lowercase() }.filter { it.isNotBlank() }
        _broadHints += findBroad(found.values, needles)
        return found.values.map { doc -> if (isHit(doc, needles)) resolveVersion(doc.copy(hit = true)) else doc }
    }

    /** Titel oder URL-Pfad, nicht der Host: `gematik` steht in jeder URL. */
    private fun isHit(
        doc: CatalogEntry,
        needles: List<String>,
    ): Boolean {
        val title = doc.title.lowercase()
        val path = pathOf(doc)
        return needles.any { it in title || it in path }
    }

    private fun pathOf(doc: CatalogEntry) = runCatching { URI.create(doc.url).path.orEmpty() }.getOrDefault("").lowercase()

    /** Meldungen zu Stichworten, die mehr als die Hälfte der [docs] treffen (erst ab [BROAD_MIN_ENTRIES] Einträgen). */
    private fun findBroad(
        docs: Collection<CatalogEntry>,
        needles: List<String>,
    ): List<String> {
        if (docs.size < BROAD_MIN_ENTRIES) return emptyList()
        val hay = docs.map { it.title.lowercase() to pathOf(it) }
        return needles.mapNotNull { n ->
            val matches = hay.count { (title, path) -> n in title || n in path }
            "'$n' trifft $matches von ${docs.size} Einträgen".takeIf { matches * 2 > docs.size }
        }
    }

    /**
     * Links einer einzelnen Einstiegsseite ohne Versionsauflösung, für `check-updates`. Anders als [discover] zählen auf
     * Seiten mit `art: release` auch die Release-Pakete `/releases/<Name>/` (Dokumenttyp `release`).
     */
    fun listed(entry: EntryPage): List<CatalogEntry> {
        _skippedLinks.clear()
        _broadHints.clear()
        val page = fetcher.fetch(URI.create(entry.url), "Einstiegsseite ${entry.url}")
        return documentLinks(page, releases = entry.art == RELEASE_DOC_TYPE).distinctBy { it.url }.map { it.copy(foundOn = entry.url) }
    }

    /** Dokumentseiten `/docs/<Typ>/<Typ>_<Name>/` im Inhalt (ohne Navigation, Seitenleiste, Kopf, Fuß). */
    private fun documentLinks(
        page: Page,
        releases: Boolean = false,
    ): List<CatalogEntry> =
        LINK
            .findAll(CONTENT_NOISE.replace(page.text(), ""))
            .mapNotNull { m ->
                val uri = resolveOrNull(page, m.groupValues[1]) ?: return@mapNotNull null
                // mailto:, javascript: u. ä. sind opake URIs ohne Pfad
                val uriPath = uri.path ?: return@mapNotNull null
                val doc = DOC_PATH.matchEntire(uriPath)?.let { it.groupValues[1] to it.groupValues[2] }
                val release = RELEASE_PATH.takeIf { releases }?.matchEntire(uriPath)?.let { RELEASE_DOC_TYPE to it.groupValues[1] }
                val (docType, name) = doc ?: release ?: return@mapNotNull null
                if (!fetcher.isAllowed(uri)) return@mapNotNull null
                val title = TAGS.replace(m.groupValues[2], "").trim().ifEmpty { name }
                CatalogEntry(title, uri.withoutQuery(), docType, null, "")
            }.toList()

    /** Wie [latest]; ohne Treffer oder bei Fehler unverändert und in [unresolvedVersions] vermerkt. */
    private fun resolveVersion(doc: CatalogEntry): CatalogEntry =
        try {
            latest(doc) ?: unresolved(doc, "kein gültiger Versionslink auf der Dokumentseite")
        } catch (e: IOException) {
            unresolved(doc, e.describe())
        }

    private fun unresolved(
        doc: CatalogEntry,
        cause: String,
    ): CatalogEntry {
        _unresolvedVersions += "${doc.title} (${doc.url}): $cause"
        return doc
    }

    /**
     * Höchste Version aus den Links `<Name>_V<x.y.z>/` der Dokumentseite, `null` ohne Treffer.
     * Fehlgeschlagener Abruf: `IOException`.
     */
    fun latest(doc: CatalogEntry): CatalogEntry? {
        val name = DOC_PATH.matchEntire(URI.create(doc.url).path)?.groupValues?.get(2) ?: return null
        val page = fetcher.fetch(URI.create(doc.url), "Dokumentseite ${doc.title}")
        val versioned = Regex("""href="([^"]*/${Regex.escape(name)}_V(\d+\.\d+\.\d+(?:-\d+)?)/?)"""")
        val best =
            versioned
                .findAll(page.text())
                .mapNotNull { m -> resolveOrNull(page, m.groupValues[1])?.let { it to m.groupValues[2] } }
                .filter { (uri, _) -> fetcher.isAllowed(uri) }
                .maxWithOrNull(compareBy(VersionOrder) { it.second }) ?: return null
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
        val RELEASE_PATH = Regex("""/releases/([^/]+)/?""")
        val CONTENT_NOISE =
            Regex("""<(nav|aside|header|footer|script|style)\b.*?</\1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    }
}

/** Prüft URLs gegen den Katalog (für `scope`, P-004): nur Katalog-URLs, außer sie stehen wörtlich im Auftrag. */
object Catalog {
    /** Vergleichsform einer URL: ohne Schrägstrich am Ende, klein geschrieben. */
    internal fun norm(url: String) = url.trimEnd('/').lowercase()

    fun requireListed(
        url: String,
        entries: List<CatalogEntry>,
        auftrag: String = "",
    ) {
        val listed = entries.any { norm(it.url) == norm(url) } || (auftrag.isNotEmpty() && auftrag.contains(url))
        require(listed) { "URL nicht im Katalog und nicht im Auftrag: $url" }
    }
}

/**
 * Liest `runs/<id>/auftrag.yaml` (`keywords`, `sourceHints`) und die Regeln, schreibt `runs/<id>/catalog.yaml`.
 * Den Katalog liest nur der Modus `neu` (Auswahl neuer Quellen). In `spec` und `korrektur` kommen die Quellen aus
 * `data/`; dort ruft `run` nichts ab, schreibt nichts und liefert `null`.
 */
object Discover {
    fun run(
        root: Path,
        runId: String,
        discoverer: Discoverer = Discoverer(),
        rulesFile: Path = root.resolve(DISCOVER_RULES),
    ): List<CatalogEntry>? {
        val dir = RunFiles.runDir(root, runId)
        val auftrag = RunFiles.yaml.readValue<Map<String, Any?>>(dir.resolve(RunFiles.AUFTRAG).toFile())
        val mode = auftrag["mode"]
        require(mode in MODES) { "${RunFiles.AUFTRAG}: mode muss neu, spec oder korrektur sein (ist: $mode)" }
        if (mode != "neu") return null
        val hints = listOf("sourceHints", "keywords").flatMap { key -> (auftrag[key] as? List<*>).orEmpty().map { it.toString() } }
        val rules = readDiscoverRules(rulesFile)
        val entries = discoverer.discover(rules.entryPages, hints)
        RunFiles.writeYaml(dir.resolve("catalog.yaml"), mapOf("entries" to entries))
        return entries
    }
}
