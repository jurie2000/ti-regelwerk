package de.tiregelwerk.sync

import com.fasterxml.jackson.module.kotlin.readValue
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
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

/** Ein Fund. `type`: `neue-version`, `geändert`, `neues-dokument`, `entfallen` oder `unklar`. */
data class Finding(
    val type: String,
    val title: String,
    val url: String,
    val oldVersion: String? = null,
    val version: String? = null,
    val sha256: String? = null,
    val note: String? = null,
) {
    /** Kennung für die Dublettenprüfung im Issue; `note` zählt nicht, Fehlermeldungen schwanken. */
    val key: String
        get() =
            MessageDigest
                .getInstance("SHA-256")
                .digest(listOf(type, url, oldVersion, version, sha256).joinToString("\n").toByteArray())
                .joinToString("") { "%02x".format(it) }
}

data class UpdateReport(
    val baselineCreated: Boolean,
    val documents: Int,
    val sources: Int,
    val findings: List<Finding>,
    val skippedLinks: List<String>,
) {
    fun headline(): String =
        "check-updates: $documents Dokumente, $sources Quellen, ${findings.size} Funde" +
            if (baselineCreated) " (erster Lauf, Vergleichsstand angelegt)" else ""
}

/**
 * `check-updates`: vergleicht die Quellen aus `data/sources/` und die Einstiegsseiten aus `rules/discover.yaml` mit dem
 * Vergleichsstand [BASELINE]. Ändert weder `data/` noch einen vorhandenen Vergleichsstand. Ausgabe unter [OUTPUT]:
 * `report.yaml`, `summary.md`, `catalog.yaml` (neuer Stand, per PR zu übernehmen) und `issue.md` (nur bei Funden, die
 * noch in keinem Issue stehen). Eine fehlgeschlagene oder leere Einstiegsseite ist eine `IOException`.
 */
class CheckUpdates(
    private val fetcher: Fetcher = Fetcher(),
    private val checker: SourcesChecker = SourcesChecker(),
) {
    private val discoverer = Discoverer(fetcher)

    fun run(
        root: Path,
        knownIssues: Path? = null,
    ): UpdateReport {
        val out = root.resolve(OUTPUT).also { it.createDirectories() }
        // Reste eines früheren Laufs dürfen nicht als Ergebnis dieses Laufs gelten.
        listOf("report.yaml", "summary.md", "catalog.yaml", "issue.md").forEach { Files.deleteIfExists(out.resolve(it)) }

        val baselineFile = root.resolve(BASELINE)
        val old = if (baselineFile.exists()) readBaseline(baselineFile) else null
        val skipped = mutableListOf<String>()
        val listed = listAll(root.resolve("rules/discover.yaml"), skipped)
        val findings = mutableListOf<Finding>()
        val versions = mutableMapOf<String, String>()

        val sources = readSources(root.resolve("data/sources"))
        findings += checkSources(sources, versions)

        if (old != null) {
            val before = old.entries.associateBy { it.url }
            before.values.filter { it.url !in listed }.forEach {
                findings += Finding("entfallen", it.title, it.url, oldVersion = it.version)
            }
            listed.values.filter { it.url !in before }.forEach { findings += newDocument(it, versions) }
        }

        val catalog =
            listed.values
                .map { doc ->
                    val version = versions[doc.url] ?: old?.entries?.firstOrNull { it.url == doc.url }?.version
                    BaselineEntry(doc.url, doc.docType, doc.title, version)
                }.sortedBy { it.url }
        RunFiles.writeYaml(out.resolve("catalog.yaml"), Baseline(catalog))
        if (old == null) {
            baselineFile.parent.createDirectories()
            RunFiles.writeYaml(baselineFile, Baseline(catalog))
        }

        val report = UpdateReport(old == null, listed.size, sources.size, findings, skipped)
        RunFiles.writeYaml(out.resolve("report.yaml"), report)
        out.resolve("summary.md").writeText(UpdateText.summary(report))
        UpdateText.issue(findings, knownKeys(knownIssues))?.let { out.resolve("issue.md").writeText(it) }
        return report
    }

    /** Alle Dokumente aller Einstiegsseiten, einmal je URL. */
    private fun listAll(
        rulesFile: Path,
        skipped: MutableList<String>,
    ): Map<String, CatalogEntry> {
        val pages = RunFiles.yaml.readValue<DiscoverRules>(rulesFile.toFile()).entryPages
        if (pages.isEmpty()) throw IOException("rules/discover.yaml: keine Einstiegsseiten")
        val found = linkedMapOf<String, CatalogEntry>()
        pages.forEach { page ->
            val docs =
                try {
                    discoverer.listed(page)
                } catch (e: IOException) {
                    throw IOException("Einstiegsseite ${page.url} nicht abrufbar: ${e.message}", e)
                }
            if (docs.isEmpty()) throw IOException("Einstiegsseite ${page.url} listet keine Dokumente")
            skipped += discoverer.skippedLinks
            docs.forEach { found.putIfAbsent(it.url, it) }
        }
        return found
    }

    private fun readBaseline(file: Path): Baseline {
        val baseline = RunFiles.yaml.readValue<Baseline>(file.toFile())
        if (baseline.entries.isEmpty()) throw IOException("$BASELINE ist leer")
        return baseline
    }

    private fun readSources(dir: Path): List<ScopeSource> =
        dir
            .listDirectoryEntries("*.yaml")
            .sorted()
            .map { file ->
                val node = RunFiles.yaml.readTree(file.toFile())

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
        versions: MutableMap<String, String>,
    ): List<Finding> =
        checker.check(sources).zip(sources).flatMap { (result, source) ->
            val findings = mutableListOf<Finding>()
            when (result.status) {
                "geändert" ->
                    findings +=
                        Finding("geändert", source.id, source.url, source.version, result.newVersion, result.sha256, result.note)

                "unklar" -> findings += Finding("unklar", source.id, source.url, source.version, note = result.note)
            }
            val page = VERSIONED_URL.matchEntire(source.url)?.groupValues?.get(1)
            if (page != null) {
                val doc = CatalogEntry(source.id, page, "", null, "")
                resolve(doc, versions).fold(
                    { latest ->
                        if (latest.version != source.version) {
                            findings += Finding("neue-version", source.id, latest.url, source.version, latest.version)
                        }
                    },
                    { findings += Finding("unklar", source.id, page, source.version, note = it.message) },
                )
            }
            findings
        }

    private fun newDocument(
        doc: CatalogEntry,
        versions: MutableMap<String, String>,
    ): Finding {
        // Release-Pakete tragen die Version im Namen und haben keine versionierten Unterseiten.
        if (doc.docType == "release") return Finding("neues-dokument", doc.title, doc.url)
        return resolve(doc, versions).fold(
            { Finding("neues-dokument", doc.title, it.url, version = it.version) },
            { Finding("unklar", doc.title, doc.url, note = "neues Dokument, ${it.message}") },
        )
    }

    private fun resolve(
        doc: CatalogEntry,
        versions: MutableMap<String, String>,
    ): Result<CatalogEntry> =
        try {
            val latest = discoverer.latest(doc) ?: throw IOException("Version nicht auflösbar")
            versions[doc.url] = requireNotNull(latest.version)
            Result.success(latest)
        } catch (e: IOException) {
            Result.failure(e)
        }

    /**
     * Fund-Kennungen aus der Ausgabe von `gh issue list --json author,body,comments`. Es zählen nur Texte des Workflows
     * selbst, sonst könnte jeder mit einem Kommentar Meldungen unterdrücken.
     */
    private fun knownKeys(file: Path?): Set<String> {
        if (file == null) return emptySet()
        return RunFiles.json
            .readTree(file.readText())
            .flatMap { issue -> listOf(issue) + issue["comments"]?.toList().orEmpty() }
            .filter { it.path("author").path("login").asText() in BOT_LOGINS }
            .flatMap { entry -> UpdateText.MARKER.findAll(entry.path("body").asText()).map { it.groupValues[1] } }
            .toSet()
    }

    companion object {
        const val BASELINE = "monitoring/catalog.yaml"
        const val OUTPUT = "runs/check-updates"
        private val BOT_LOGINS = setOf("github-actions", "app/github-actions")
        private val VERSIONED_URL = Regex("""(.*/docs/[A-Za-z]+/[^/]+/)[^/]+_V\d+\.\d+\.\d+(?:-\d+)?/?""")
    }
}
