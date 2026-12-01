package de.tiregelwerk.sync

import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/** Abgerufene Seite: Ziel nach Weiterleitungen, Inhalt und Content-Type. */
class Page(
    val finalUri: URI,
    val body: ByteArray,
    val contentType: String,
) {
    val isHtml get() = contentType.contains("html", ignoreCase = true)

    fun text() = String(body, Charsets.UTF_8)
}

/**
 * Gemeinsamer Abruf für `sources-check` und `discover`: nur [allowedHosts] (und Subdomains) über [allowedSchemes],
 * jede Weiterleitung wird erneut geprüft, mit Timeout und Größenlimit.
 */
class Fetcher(
    private val allowedHosts: Set<String> = DEFAULT_HOSTS,
    private val allowedSchemes: Set<String> = setOf("https"),
    private val timeout: Duration = Duration.ofSeconds(30),
    private val maxBytes: Int = 20 * 1024 * 1024,
    private val fixtures: Path? = null,
) {
    private val client =
        HttpClient
            .newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(timeout)
            .build()

    fun isAllowed(uri: URI): Boolean {
        val host = uri.host?.lowercase()
        return uri.scheme in allowedSchemes && host != null && allowedHosts.any { host == it || host.endsWith(".$it") }
    }

    fun requireAllowed(
        uri: URI,
        label: String,
    ) = require(isAllowed(uri)) { "$label: Abruf von $uri nicht erlaubt (nur ${allowedHosts.joinToString()})" }

    /** Ruft [start] ab. Nicht erlaubtes Ziel: `IllegalArgumentException`; HTTP-Fehler, Limits: `IOException`. */
    fun fetch(
        start: URI,
        label: String,
    ): Page {
        requireAllowed(start, label)
        if (fixtures != null) return fromFixture(start, label)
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
                    requireAllowed(uri, label)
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

    /** Offline-Modus (Trockenlauf): `https://<host>/<pfad>/` liest `<fixtures>/<host>/<pfad>/index.html`, sonst die Datei. */
    private fun fromFixture(
        uri: URI,
        label: String,
    ): Page {
        val rel = uri.path.trimStart('/').let { if (it.isEmpty() || it.endsWith("/")) it + "index.html" else it }
        val base = fixtures!!.resolve(uri.host.lowercase()).normalize()
        val file = base.resolve(rel).normalize()
        if (!file.startsWith(base)) throw IOException("Ungültiger Fixture-Pfad: ${uri.path}")
        if (!Files.isRegularFile(file)) throw IOException("HTTP 404 (Fixture fehlt: $uri)")
        val type = if (file.fileName.toString().endsWith(".pdf")) "application/pdf" else "text/html; charset=utf-8"
        return Page(uri, Files.readAllBytes(file), type)
    }

    companion object {
        val DEFAULT_HOSTS = setOf("gematik.de", "fachportal.gematik.de", "gemspec.gematik.de")
        private const val MAX_REDIRECTS = 5
    }
}
