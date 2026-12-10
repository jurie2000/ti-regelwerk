package de.tiregelwerk.sync.gemeinsam.umsetzung

import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/** Abgerufene Seite: Ziel nach Weiterleitungen, Inhalt und Content-Type. */
class Page(
    val finalUri: URI,
    val body: ByteArray,
    val contentType: String,
) {
    val isHtml get() = contentType.contains("html", ignoreCase = true)

    val isPdf get() = !isHtml && body.size > 4 && String(body, 0, 5, Charsets.ISO_8859_1).startsWith("%PDF-")

    fun text() = String(body, Charsets.UTF_8)
}

/** Ursache als Text; manche Ausnahmen haben keine Meldung. */
internal fun Throwable.describe(): String = message ?: javaClass.simpleName

/** Fehler, bei dem ein neuer Versuch nichts ändert. */
private class PermanentFetchException(
    message: String,
) : IOException(message)

/**
 * Gemeinsamer Abruf für `sources-check` und `discover`: nur genau die [allowedHosts] über [allowedSchemes], ohne
 * Userinfo, bei https nur Port 443. Jede Weiterleitung wird erneut geprüft, mit Timeout (auch für den Antwortkörper)
 * und Größenlimit. Vorübergehende Fehler werden bis zu [ATTEMPTS]-mal versucht, mit wachsender Pause ab [retryPause].
 */
class Fetcher(
    private val allowedHosts: Set<String> = DEFAULT_HOSTS,
    private val allowedSchemes: Set<String> = setOf("https"),
    private val timeout: Duration = Duration.ofSeconds(30),
    private val maxBytes: Int = 20 * 1024 * 1024,
    private val fixtures: Path? = null,
    private val retryPause: Duration = Duration.ofSeconds(1),
) {
    private val client =
        HttpClient
            .newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(timeout)
            .build()

    fun isAllowed(uri: URI): Boolean {
        val host = uri.host?.lowercase()
        val portAllowed = uri.scheme != "https" || uri.port == -1 || uri.port == HTTPS_PORT
        return uri.scheme in allowedSchemes && host in allowedHosts && uri.rawUserInfo == null && portAllowed
    }

    fun requireAllowed(
        uri: URI,
        label: String,
    ) = require(isAllowed(uri)) { "$label: Abruf von $uri nicht erlaubt (nur ${allowedHosts.joinToString()})" }

    /**
     * Ruft [start] ab. Nicht erlaubte Start-URL: `IllegalArgumentException`; HTTP-Fehler, Limits und nicht erlaubte
     * Weiterleitungen: `IOException`.
     */
    fun fetch(
        start: URI,
        label: String,
    ): Page {
        requireAllowed(start, label)
        if (fixtures != null) return fromFixture(start, label)
        repeat(ATTEMPTS - 1) { attempt ->
            try {
                return fetchOnce(start, label)
            } catch (e: PermanentFetchException) {
                throw e
            } catch (_: IOException) {
                pause(attempt)
            }
        }
        return fetchOnce(start, label)
    }

    /** Verdoppelt die Pause je Versuch, plus Jitter bis zu einer Grundpause. */
    private fun pause(attempt: Int) {
        val base = retryPause.toMillis()
        if (base > 0) Thread.sleep((base shl attempt) + Random.nextLong(base))
    }

    private fun fetchOnce(
        start: URI,
        label: String,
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
                    uri = redirectTarget(uri, location, label)
                } else {
                    if (status != 200) throw httpError(status)
                    val bytes = readBody(stream)
                    if (bytes.size > maxBytes) throw PermanentFetchException("Größenlimit $maxBytes Bytes überschritten")
                    return Page(uri, bytes, response.headers().firstValue("Content-Type").orElse(""))
                }
            }
        }
        throw PermanentFetchException("Mehr als $MAX_REDIRECTS Weiterleitungen")
    }

    private fun redirectTarget(
        from: URI,
        location: String,
        label: String,
    ): URI =
        try {
            from.resolve(location).also { requireAllowed(it, label) }
        } catch (e: IllegalArgumentException) {
            throw PermanentFetchException("Weiterleitung abgelehnt: ${e.describe()}")
        }

    private fun httpError(status: Int): IOException =
        if (status == TOO_MANY_REQUESTS || status >= SERVER_ERROR) {
            IOException("HTTP $status")
        } else {
            PermanentFetchException("HTTP $status")
        }

    /** Liest höchstens [maxBytes] + 1 Bytes; nach Ablauf von [timeout] wird der Stream geschlossen. */
    private fun readBody(stream: InputStream): ByteArray {
        val expired = AtomicBoolean()
        val watchdog = CompletableFuture<Unit>()
        watchdog.orTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS).whenComplete { _, error ->
            if (error is TimeoutException) {
                expired.set(true)
                stream.close()
            }
        }

        fun timedOut() = IOException("Zeitlimit ${timeout.toMillis()} ms beim Lesen überschritten")
        return try {
            val bytes = stream.readNBytes(maxBytes + 1)
            if (expired.get()) throw timedOut()
            bytes
        } catch (e: IOException) {
            throw if (expired.get()) timedOut() else e
        } finally {
            watchdog.complete(Unit)
        }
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
        /** `www.gematik.de`: Ziel der Weiterleitung von `gematik.de`. */
        val DEFAULT_HOSTS = setOf("gematik.de", "www.gematik.de", "fachportal.gematik.de", "gemspec.gematik.de")
        private const val MAX_REDIRECTS = 5
        private const val ATTEMPTS = 3
        private const val HTTPS_PORT = 443
        private const val TOO_MANY_REQUESTS = 429
        private const val SERVER_ERROR = 500
    }
}
