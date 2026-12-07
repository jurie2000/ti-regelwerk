package de.tiregelwerk.sync.ablauf.umsetzung

import com.fasterxml.jackson.annotation.JsonValue
import com.fasterxml.jackson.module.kotlin.readValue
import de.tiregelwerk.sync.discover.umsetzung.CatalogEntry
import de.tiregelwerk.sync.discover.umsetzung.DISCOVER_RULES
import de.tiregelwerk.sync.discover.umsetzung.Discoverer
import de.tiregelwerk.sync.discover.umsetzung.RELEASE_DOC_TYPE
import de.tiregelwerk.sync.discover.umsetzung.readDiscoverRules
import de.tiregelwerk.sync.gemeinsam.umsetzung.Fetcher
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.describe
import de.tiregelwerk.sync.gemeinsam.umsetzung.reading
import de.tiregelwerk.sync.gemeinsam.umsetzung.sha256Hex
import de.tiregelwerk.sync.sourcescheck.umsetzung.ScopeSource
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourceResult
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourcesChecker
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.writeText

/** Ein Dokument im Vergleichsstand: nur Metadaten, keine Spec-Texte. */
data class BaselineEntry(
    val url: String,
    val docType: String,
    val title: String,
    val version: String? = null,
)

data class Baseline(
    val entries: List<BaselineEntry>,
)

/** Art eines Fundes; die Reihenfolge ist die der Ausgabe. */
enum class FindingType(
    @get:JsonValue val code: String,
    val heading: String,
) {
    NEW_VERSION("neue-version", "Neue Version"),
    CHANGED("geändert", "Geändert"),
    NEW_DOCUMENT("neues-dokument", "Neues Dokument"),
    REMOVED("entfallen", "Entfallen (nichts löschen, nur prüfen)"),
    UNCLEAR("unklar", "Unklar"),
}

/** Ein Fund. */
data class Finding(
    val type: FindingType,
    val title: String,
    val url: String,
    val oldVersion: String? = null,
    val version: String? = null,
    val sha256: String? = null,
    val note: String? = null,
) {
    /** Kennung für die Dublettenprüfung im Issue; `note` zählt nicht, Fehlermeldungen schwanken. */
    val key: String
        get() = sha256Hex(listOf(type.code, url, oldVersion, version, sha256).joinToString("\n").toByteArray())
}

data class UpdateReport(
    val baselineCreated: Boolean,
    val documentCount: Int,
    val sourceCount: Int,
    val findings: List<Finding>,
    val skippedLinks: List<String>,
) {
    fun headline(): String {
        val unclear = findings.count { it.type == FindingType.UNCLEAR }
        return "check-updates: $documentCount Dokumente, $sourceCount Quellen, ${findings.size} Funde" +
            (if (unclear > 0) " (davon $unclear unklar)" else "") +
            if (baselineCreated) " (erster Lauf, Vergleichsstand angelegt)" else ""
    }
}

/** Dokumente aller Einstiegsseiten, je URL einmal. */
private data class Listing(
    val documentsByUrl: Map<String, CatalogEntry>,
    val skippedLinks: List<String>,
)

/** Ergebnis der Vergleiche: Funde und die dabei aufgelösten Versionen je Dokumentseite. */
private data class Checked(
    val findings: List<Finding>,
    val versionsByUrl: Map<String, String>,
    val skippedLinks: List<String>,
)

/**
 * `check-updates`: vergleicht die Quellen aus `data/sources/` und die Einstiegsseiten aus `rules/discover.yaml` mit dem
 * Vergleichsstand [BASELINE]. Ändert weder `data/` noch einen vorhandenen Vergleichsstand. Ausgabe unter [OUTPUT]:
 * `report.yaml`, `summary.md`, `catalog.yaml` (neuer Stand, per PR zu übernehmen) und `issue.md` (nur bei Funden, die
 * noch in keinem Issue stehen). Eine fehlgeschlagene oder leere Einstiegsseite ist eine `IOException`.
 */
class CheckUpdates(
    private val fetcher: Fetcher = Fetcher(),
    private val sourcesChecker: SourcesChecker = SourcesChecker(),
) {
    private val discoverer = Discoverer(fetcher)

    /** Löst Versionen über die Dokumentseite auf und merkt sich Ergebnisse und übersprungene Links eines Laufs. */
    private inner class VersionResolver {
        val versionsByUrl = mutableMapOf<String, String>()
        val skippedLinks = linkedSetOf<String>()

        fun resolveAndRememberVersion(doc: CatalogEntry): Result<CatalogEntry> {
            val latest =
                try {
                    discoverer.latest(doc)
                } catch (e: IOException) {
                    return Result.failure(e)
                } finally {
                    skippedLinks += discoverer.skippedLinks
                }
            val version = latest?.version ?: return Result.failure(IOException("Version nicht auflösbar"))
            versionsByUrl[doc.url] = version
            return Result.success(latest)
        }
    }

    fun run(
        root: Path,
        knownIssues: Path? = null,
    ): UpdateReport {
        val out = root.resolve(OUTPUT).also { it.createDirectories() }
        clearOutput(out)

        val baselineFile = root.resolve(BASELINE)
        val baseline = if (baselineFile.exists()) readBaseline(baselineFile) else null
        val baselineByUrl =
            baseline
                ?.entries
                .orEmpty()
                .associateBy { it.url }
        val known = knownIssues?.let { UpdateText.knownKeys(it) } ?: KnownKeys()
        val listing = listEntryPageDocuments(root.resolve(DISCOVER_RULES))
        val sources = readSources(root.resolve("data/sources"))
        val checked = compareWithBaseline(sources, listing, baselineByUrl.takeIf { baseline != null })

        val catalog = buildCatalog(listing, baselineByUrl, checked.versionsByUrl)
        if (baseline == null) {
            baselineFile.parent.createDirectories()
            RunFiles.writeYaml(baselineFile, catalog)
        }
        val report =
            UpdateReport(
                baselineCreated = baseline == null,
                documentCount = listing.documentsByUrl.size,
                sourceCount = sources.size,
                findings = checked.findings,
                skippedLinks = (listing.skippedLinks + checked.skippedLinks).distinct(),
            )
        writeOutputs(out, report, catalog, known)
        return report
    }

    /** Reste eines früheren Laufs dürfen nicht als Ergebnis dieses Laufs gelten. */
    private fun clearOutput(out: Path) =
        listOf("report.yaml", "summary.md", "catalog.yaml", "issue.md").forEach { Files.deleteIfExists(out.resolve(it)) }

    /** Ohne Vergleichsstand ([baselineByUrl] ist `null`) werden nur die Quellen geprüft. */
    private fun compareWithBaseline(
        sources: List<ScopeSource>,
        listing: Listing,
        baselineByUrl: Map<String, BaselineEntry>?,
    ): Checked {
        val resolver = VersionResolver()
        val findings =
            buildList {
                addAll(checkSources(sources, resolver))
                if (baselineByUrl != null) {
                    baselineByUrl.values
                        .filter { it.url !in listing.documentsByUrl }
                        .forEach { add(Finding(FindingType.REMOVED, it.title, it.url, oldVersion = it.version)) }
                    listing.documentsByUrl.values
                        .filter { it.url !in baselineByUrl }
                        .forEach { add(newDocument(it, resolver)) }
                }
            }
        return Checked(findings, resolver.versionsByUrl, resolver.skippedLinks.toList())
    }

    private fun buildCatalog(
        listing: Listing,
        baselineByUrl: Map<String, BaselineEntry>,
        versionsByUrl: Map<String, String>,
    ): Baseline =
        Baseline(
            listing.documentsByUrl.values
                .map { doc ->
                    val version = versionsByUrl[doc.url] ?: baselineByUrl[doc.url]?.version
                    BaselineEntry(doc.url, doc.docType, doc.title, version)
                }.sortedBy { it.url },
        )

    private fun writeOutputs(
        out: Path,
        report: UpdateReport,
        catalog: Baseline,
        known: KnownKeys,
    ) {
        RunFiles.writeYaml(out.resolve("catalog.yaml"), catalog)
        RunFiles.writeYaml(out.resolve("report.yaml"), report)
        out.resolve("summary.md").writeText(UpdateText.summary(report))
        UpdateText.issue(report.findings, known)?.let { out.resolve("issue.md").writeText(it) }
    }

    private fun listEntryPageDocuments(rulesFile: Path): Listing {
        val pages = readDiscoverRules(rulesFile).entryPages
        if (pages.isEmpty()) throw IOException("$rulesFile: keine Einstiegsseiten")
        val found = linkedMapOf<String, CatalogEntry>()
        val skipped = mutableListOf<String>()
        pages.forEach { page ->
            val docs =
                try {
                    discoverer.listed(page)
                } catch (e: IOException) {
                    throw IOException("Einstiegsseite ${page.url} nicht abrufbar: ${e.describe()}", e)
                }
            if (docs.isEmpty()) throw IOException("Einstiegsseite ${page.url} listet keine Dokumente")
            skipped += discoverer.skippedLinks
            docs.forEach { found.putIfAbsent(it.url, it) }
        }
        return Listing(found, skipped)
    }

    private fun readBaseline(file: Path): Baseline {
        val baseline = reading(file) { RunFiles.yaml.readValue<Baseline>(file.toFile()) }
        if (baseline.entries.isEmpty()) throw IOException("$file ist leer")
        return baseline
    }

    private fun readSources(dir: Path): List<ScopeSource> =
        reading(dir) { dir.listDirectoryEntries("*.yaml") }
            .sorted()
            .map { file ->
                val node = reading(file) { RunFiles.yaml.readTree(file.toFile()) }

                fun text(name: String) = node[name]?.asText()
                ScopeSource(
                    id = requireNotNull(text("id")) { "$file: id fehlt" },
                    url = requireNotNull(text("url")) { "$file: url fehlt" },
                    version = text("version"),
                    sha256 = text("sha256"),
                )
            }

    /**
     * Je Quelle: Hash an der erfassten URL (`sources-check`) und höchste Version auf der Dokumentseite darüber. Die
     * erfasste URL enthält die Version, eine neue Version zeigt sich daher nur auf der Dokumentseite.
     */
    private fun checkSources(
        sources: List<ScopeSource>,
        resolver: VersionResolver,
    ): List<Finding> =
        sourcesChecker.check(sources).zip(sources).flatMap { (result, source) ->
            listOfNotNull(hashFinding(result, source), versionFinding(source, resolver))
        }

    private fun hashFinding(
        result: SourceResult,
        source: ScopeSource,
    ): Finding? =
        when (result.status) {
            "geändert" ->
                Finding(FindingType.CHANGED, source.id, source.url, source.version, result.newVersion, result.sha256, result.note)

            "unklar" -> Finding(FindingType.UNCLEAR, source.id, source.url, source.version, note = result.note)

            else -> null
        }

    private fun versionFinding(
        source: ScopeSource,
        resolver: VersionResolver,
    ): Finding? {
        val page = VERSIONED_URL.matchEntire(source.url)?.groupValues?.get(1) ?: return null
        return resolver.resolveAndRememberVersion(CatalogEntry(source.id, page, "", null, "")).fold(
            { latest ->
                Finding(FindingType.NEW_VERSION, source.id, latest.url, source.version, latest.version)
                    .takeIf { latest.version != source.version }
            },
            { Finding(FindingType.UNCLEAR, source.id, page, source.version, note = it.describe()) },
        )
    }

    private fun newDocument(
        doc: CatalogEntry,
        resolver: VersionResolver,
    ): Finding {
        // Release-Pakete tragen die Version im Namen und haben keine versionierten Unterseiten.
        if (doc.docType == RELEASE_DOC_TYPE) return Finding(FindingType.NEW_DOCUMENT, doc.title, doc.url)
        return resolver.resolveAndRememberVersion(doc).fold(
            { Finding(FindingType.NEW_DOCUMENT, doc.title, it.url, version = it.version) },
            { Finding(FindingType.UNCLEAR, doc.title, doc.url, note = "neues Dokument, ${it.describe()}") },
        )
    }

    companion object {
        const val BASELINE = "monitoring/catalog.yaml"
        const val OUTPUT = "runs/check-updates"
        private val VERSIONED_URL = Regex("""(.*/docs/[A-Za-z]+/[^/]+/)[^/]+_V\d+\.\d+\.\d+(?:-\d+)?/?""")
    }
}
