package de.tiregelwerk.sync.sourcescheck.umsetzung

import com.fasterxml.jackson.module.kotlin.convertValue
import de.tiregelwerk.sync.gemeinsam.umsetzung.Fetcher
import de.tiregelwerk.sync.gemeinsam.umsetzung.Page
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.describe
import de.tiregelwerk.sync.gemeinsam.umsetzung.sha256Hex
import java.io.IOException
import java.net.URI
import java.nio.file.Path
import java.time.Duration
import java.time.LocalDate

/** Eine Quelle aus `scope.yaml`; `version` und `sha256` sind der bisherige Stand aus `data/sources/` (bei `neu` leer). */
data class ScopeSource(
    val id: String,
    val url: String,
    val version: String? = null,
    val sha256: String? = null,
)

/** Ergebnis je Quelle in `sources.yaml`. `status`: `unverändert`, `geändert`, `neu` oder `unklar`. */
data class SourceResult(
    val id: String,
    val url: String,
    val resolvedUrl: String,
    val oldVersion: String?,
    val newVersion: String?,
    val sha256: String?,
    val retrieved: String,
    val status: String,
    val note: String? = null,
)

/**
 * `sources-check`: ruft Quellen ab, löst die Version auf, bildet den Hash.
 * Abruf nur von [allowedHosts] (auch jede Weiterleitung wird geprüft); sonst `IllegalArgumentException` vor dem Abruf.
 */
class SourcesChecker(
    private val allowedHosts: Set<String> = Fetcher.DEFAULT_HOSTS,
    private val allowedSchemes: Set<String> = setOf("https"),
    private val timeout: Duration = Duration.ofSeconds(30),
    private val maxBytes: Int = 20 * 1024 * 1024,
    fixtures: java.nio.file.Path? = null,
    retryPause: Duration = Duration.ofSeconds(1),
    private val today: () -> LocalDate = LocalDate::now,
) {
    private val fetcher = Fetcher(allowedHosts, allowedSchemes, timeout, maxBytes, fixtures, retryPause)

    fun check(sources: List<ScopeSource>): List<SourceResult> {
        sources.forEach { fetcher.requireAllowed(URI.create(it.url), "Quelle ${it.id}") }
        return sources.map(::checkOne)
    }

    private fun checkOne(source: ScopeSource): SourceResult {
        val retrieved = today().toString()

        fun result(
            status: String,
            resolved: String,
            version: String? = null,
            hash: String? = null,
            note: String? = null,
        ) = SourceResult(source.id, source.url, resolved, source.version, version, hash, retrieved, status, note)
        return try {
            val page = fetcher.fetch(URI.create(source.url), "Quelle ${source.id}")
            val version = resolveVersion(page)
            val hash = sha256(page)
            when {
                version == null -> result("unklar", page.finalUri.toString(), null, hash, "Version nicht auflösbar")
                source.version == null -> result("neu", page.finalUri.toString(), version, hash)
                source.version == version && source.sha256 == hash ->
                    result("unverändert", page.finalUri.toString(), version, hash)
                else ->
                    result(
                        "geändert",
                        page.finalUri.toString(),
                        version,
                        hash,
                        if (source.version == version) "Version gleich, Hash weicht ab" else null,
                    )
            }
        } catch (e: IOException) {
            result("unklar", source.url, note = "Abruf fehlgeschlagen: ${e.describe()}")
        }
    }

    /** Version aus dem aufgelösten Pfad, sonst aus dem HTML-Titel; `latest` zählt nie als Version. */
    private fun resolveVersion(page: Page): String? {
        VERSION.findAll(page.finalUri.path).lastOrNull()?.let { return it.groupValues[1] }
        if (!page.isHtml) return null
        val title = TITLE.find(page.text())?.groupValues?.get(1) ?: return null
        return TITLE_VERSION
            .findAll(title)
            .lastOrNull()
            ?.groupValues
            ?.get(1)
    }

    /** HTML ohne Navigation, Kopf, Fuß, Skripte und Stile (ändert sich ohne inhaltliche Änderung); PDF: rohe Bytes. */
    private fun sha256(page: Page): String {
        val bytes =
            if (page.isHtml) {
                NOISE.replace(page.text(), "").toByteArray(Charsets.UTF_8)
            } else {
                page.body
            }
        return sha256Hex(bytes)
    }

    companion object {
        private val VERSION = Regex("""[_/]V?(\d+\.\d+\.\d+(?:-\d+)?)(?![\d.])""")
        private val TITLE_VERSION = Regex("""(?<![\d.])(\d+\.\d+\.\d+(?:-\d+)?)(?![\d.])""")
        private val TITLE = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val NOISE =
            Regex(
                """<(nav|header|footer|script|style)\b.*?</\1>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
            )
    }
}

/** Liest `runs/<id>/scope.yaml`, schreibt `runs/<id>/sources.yaml` (atomar). */
object SourcesCheck {
    fun run(
        root: Path,
        runId: String,
        checker: SourcesChecker = SourcesChecker(),
    ): List<SourceResult> {
        val dir = RunFiles.runDir(root, runId)
        val node =
            RunFiles.yaml.readTree(dir.resolve("scope.yaml").toFile())["sources"]
                ?: throw IllegalArgumentException("scope.yaml: sources fehlt")
        val results = checker.check(RunFiles.yaml.convertValue<List<ScopeSource>>(node))
        RunFiles.writeYaml(dir.resolve("sources.yaml"), mapOf("sources" to results))
        return results
    }
}
