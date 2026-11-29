package de.tiregelwerk.sync

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator
import com.fasterxml.jackson.module.kotlin.readValue
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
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
 * `sources-check` (docs/001-pflege.md, Abschnitt 5): ruft Quellen ab, löst die Version auf, bildet den Hash.
 * Abruf nur von [allowedHosts] (auch jede Weiterleitung wird geprüft); sonst `IllegalArgumentException` vor dem Abruf.
 */
class SourcesChecker(
    private val allowedHosts: Set<String> = DEFAULT_HOSTS,
    private val allowedSchemes: Set<String> = setOf("https"),
    private val timeout: Duration = Duration.ofSeconds(30),
    private val maxBytes: Int = 20 * 1024 * 1024,
    private val today: () -> LocalDate = LocalDate::now,
) {
    private val client =
        HttpClient
            .newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(timeout)
            .build()

    fun check(sources: List<ScopeSource>): List<SourceResult> {
        sources.forEach { requireAllowed(URI.create(it.url), it.id) }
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
            val page = fetch(URI.create(source.url), source.id)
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
            result("unklar", source.url, note = "Abruf fehlgeschlagen: ${e.message}")
        }
    }

    private class Page(
        val finalUri: URI,
        val body: ByteArray,
        val contentType: String,
    )

    private fun requireAllowed(
        uri: URI,
        id: String,
    ) {
        val host = uri.host?.lowercase()
        require(uri.scheme in allowedSchemes && host != null && allowedHosts.any { host == it || host.endsWith(".$it") }) {
            "Quelle $id: Abruf von $uri nicht erlaubt (nur ${allowedHosts.joinToString()})"
        }
    }

    private fun fetch(
        start: URI,
        id: String,
    ): Page {
        var uri = start
        repeat(MAX_REDIRECTS + 1) {
            val request =
                HttpRequest
                    .newBuilder(uri)
                    .timeout(timeout)
                    .GET()
                    .build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
            response.body().use { stream ->
                val status = response.statusCode()
                if (status in 300..399) {
                    val location = response.headers().firstValue("Location").orElseThrow { IOException("Weiterleitung ohne Ziel") }
                    uri = uri.resolve(location)
                    requireAllowed(uri, id)
                } else {
                    if (status != 200) throw IOException("HTTP $status")
                    val bytes = stream.readNBytes(maxBytes + 1)
                    if (bytes.size > maxBytes) throw IOException("Größenlimit $maxBytes Bytes überschritten")
                    return Page(uri, bytes, response.headers().firstValue("Content-Type").orElse(""))
                }
            }
        }
        throw IOException("Mehr als $MAX_REDIRECTS Weiterleitungen")
    }

    /** Version aus dem aufgelösten Pfad, sonst aus dem HTML-Titel; `latest` zählt nie als Version. */
    private fun resolveVersion(page: Page): String? {
        VERSION.findAll(page.finalUri.path).lastOrNull()?.let { return it.groupValues[1] }
        if (!page.contentType.contains("html", ignoreCase = true)) return null
        val title = TITLE.find(String(page.body, Charsets.UTF_8))?.groupValues?.get(1) ?: return null
        return TITLE_VERSION
            .findAll(title)
            .lastOrNull()
            ?.groupValues
            ?.get(1)
    }

    /** HTML ohne Navigation, Kopf, Fuß, Skripte und Stile (ändert sich ohne inhaltliche Änderung); PDF: rohe Bytes. */
    private fun sha256(page: Page): String {
        val bytes =
            if (page.contentType.contains("html", ignoreCase = true)) {
                NOISE.replace(String(page.body, Charsets.UTF_8), "").toByteArray(Charsets.UTF_8)
            } else {
                page.body
            }
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }

    companion object {
        val DEFAULT_HOSTS = setOf("gematik.de", "fachportal.gematik.de", "gemspec.gematik.de")
        private const val MAX_REDIRECTS = 5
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
    private val yaml =
        ObjectMapper(
            YAMLFactory().disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER).enable(YAMLGenerator.Feature.MINIMIZE_QUOTES),
        ).registerKotlinModule().setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)

    fun run(
        root: Path,
        runId: String,
        checker: SourcesChecker = SourcesChecker(),
    ): List<SourceResult> {
        require(RUN_ID.matches(runId)) { "Ungültige Lauf-ID: $runId" }
        val dir = root.resolve("runs/$runId")
        val scope = yaml.readValue<Map<String, List<ScopeSource>>>(dir.resolve("scope.yaml").toFile())
        val results = checker.check(scope["sources"] ?: throw IllegalArgumentException("scope.yaml: sources fehlt"))
        val tmp = Files.createTempFile(dir, "sources", ".tmp")
        try {
            yaml.writeValue(tmp.toFile(), mapOf("sources" to results))
            Files.move(tmp, dir.resolve("sources.yaml"), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(tmp)
        }
        return results
    }

    private val RUN_ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
}
