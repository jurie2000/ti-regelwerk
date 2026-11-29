package de.tiregelwerk.sync

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.net.InetSocketAddress
import java.nio.file.Path
import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourcesCheckTest {
    @TempDir
    lateinit var root: Path

    private lateinit var server: HttpServer
    private val hits = AtomicInteger()
    private val base get() = "http://localhost:${server.address.port}"

    private fun html(
        title: String,
        nav: String = "Menü",
    ) = "<html><head><title>$title</title></head><body><nav>$nav</nav><p>Inhalt</p></body></html>".toByteArray()

    @BeforeEach
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        fun serve(
            path: String,
            type: String,
            body: ByteArray,
        ) = server.createContext(path) {
            hits.incrementAndGet()
            it.responseHeaders.add("Content-Type", type)
            it.sendResponseHeaders(200, body.size.toLong())
            it.responseBody.use { s -> s.write(body) }
        }
        serve("/docs/gemSpec_KT_V3.1.0/", "text/html", html("gemSpec_KT"))
        serve("/docs/gemSpec_KT_V3.1.0/nav", "text/html", html("gemSpec_KT", nav = "anderes Menü"))
        serve("/versionslos/", "text/html", html("Ohne Nummer"))
        serve("/titel/", "text/html", html("gemSpec_X Version 2.0.1"))
        serve("/doc.pdf", "application/pdf", byteArrayOf(1, 2, 3))
        serve("/gross/gemSpec_G_V1.0.0", "application/pdf", ByteArray(2048))
        server.createContext("/latest/") {
            hits.incrementAndGet()
            it.responseHeaders.add("Location", "/docs/gemSpec_KT_V3.1.0/")
            it.sendResponseHeaders(302, -1)
        }
        server.createContext("/latest-ohne-version/") {
            hits.incrementAndGet()
            it.responseHeaders.add("Location", "/versionslos/")
            it.sendResponseHeaders(302, -1)
        }
        server.createContext("/raus/") {
            hits.incrementAndGet()
            it.responseHeaders.add("Location", "http://127.0.0.1:${server.address.port}/doc.pdf")
            it.sendResponseHeaders(302, -1)
        }
        server.createContext("/fehler/") {
            it.sendResponseHeaders(500, -1)
            it.close()
        }
        server.start()
    }

    @AfterEach
    fun stop() = server.stop(0)

    private fun checker(maxBytes: Int = 1024 * 1024) =
        SourcesChecker(setOf("localhost"), setOf("http"), Duration.ofSeconds(5), maxBytes) { LocalDate.parse("2026-12-07") }

    private fun check(
        path: String,
        old: ScopeSource? = null,
        maxBytes: Int = 1024 * 1024,
    ) = checker(maxBytes).check(listOf(ScopeSource("gemSpec_KT", "$base$path", old?.version, old?.sha256))).single()

    @Test
    fun `erlaubter Host mit Version im Pfad ist neu`() {
        val r = check("/docs/gemSpec_KT_V3.1.0/")
        assertEquals("neu", r.status)
        assertEquals("3.1.0", r.newVersion)
        assertEquals("2026-12-07", r.retrieved)
        assertTrue(Regex("[0-9a-f]{64}").matches(r.sha256!!))
    }

    @Test
    fun `verbotener Host wird ohne Abruf abgelehnt`() {
        val bad = ScopeSource("gemSpec_KT", "http://127.0.0.1:${server.address.port}/doc.pdf")
        val ok = ScopeSource("gemSpec_X", "$base/doc.pdf")
        assertThrows<IllegalArgumentException> { checker().check(listOf(ok, bad)) }
        assertEquals(0, hits.get())
    }

    @Test
    fun `falsches Schema und Host mit angehängter Allowlist-Domain werden abgelehnt`() {
        assertThrows<IllegalArgumentException> { SourcesChecker().check(listOf(ScopeSource("a", "http://gemspec.gematik.de/x"))) }
        assertThrows<IllegalArgumentException> { SourcesChecker().check(listOf(ScopeSource("a", "https://gematik.de.evil.example/x"))) }
        assertThrows<IllegalArgumentException> { SourcesChecker().check(listOf(ScopeSource("a", "https://evilgematik.de/x"))) }
    }

    @Test
    fun `latest mit Weiterleitung löst die Version aus dem Ziel auf`() {
        val r = check("/latest/")
        assertEquals("3.1.0", r.newVersion)
        assertEquals("$base/docs/gemSpec_KT_V3.1.0/", r.resolvedUrl)
        assertEquals("neu", r.status)
    }

    @Test
    fun `latest ohne auflösbare Version ist unklar`() {
        val r = check("/latest-ohne-version/")
        assertEquals("unklar", r.status)
        assertNull(r.newVersion)
    }

    @Test
    fun `Version aus dem HTML-Titel, wenn der Pfad keine hat`() {
        assertEquals("2.0.1", check("/titel/").newVersion)
    }

    @Test
    fun `Weiterleitung auf nicht erlaubten Host wird abgelehnt`() {
        assertThrows<IllegalArgumentException> { check("/raus/") }
    }

    @Test
    fun `unveränderter Hash und Version ergeben unverändert, anderer Hash geändert`() {
        val first = check("/docs/gemSpec_KT_V3.1.0/")
        val same = check("/docs/gemSpec_KT_V3.1.0/", ScopeSource("x", "", first.newVersion, first.sha256))
        assertEquals("unverändert", same.status)
        val changed = check("/docs/gemSpec_KT_V3.1.0/", ScopeSource("x", "", "3.1.0", "0".repeat(64)))
        assertEquals("geändert", changed.status)
        assertEquals("Version gleich, Hash weicht ab", changed.note)
        assertEquals("geändert", check("/docs/gemSpec_KT_V3.1.0/", ScopeSource("x", "", "3.0.0", first.sha256)).status)
    }

    @Test
    fun `Navigation fließt nicht in den Hash ein, PDF-Bytes schon`() {
        assertEquals(check("/docs/gemSpec_KT_V3.1.0/").sha256, check("/docs/gemSpec_KT_V3.1.0/nav").sha256)
        assertNotEquals(check("/docs/gemSpec_KT_V3.1.0/").sha256, check("/doc.pdf").sha256)
    }

    @Test
    fun `Größenlimit und HTTP-Fehler ergeben unklar mit Notiz`() {
        assertEquals("unklar", check("/gross/gemSpec_G_V1.0.0", maxBytes = 1024).status)
        assertTrue(check("/gross/gemSpec_G_V1.0.0", maxBytes = 1024).note!!.contains("Größenlimit"))
        assertTrue(check("/fehler/").note!!.contains("HTTP 500"))
        assertEquals("unklar", check("/gibt-es-nicht/").status)
    }

    @Test
    fun `run liest scope yaml und schreibt sources yaml, Fehler schreibt nichts`() {
        val dir = root.resolve("runs/r1").also { it.createDirectories() }
        dir.resolve("scope.yaml").writeText(
            "mode: spec\nentries: [a]\nnewSources: []\nsources:\n  - {id: gemSpec_KT, url: \"$base/docs/gemSpec_KT_V3.1.0/\"}\n",
        )
        val results = SourcesCheck.run(root, "r1", checker())
        assertEquals(listOf("neu"), results.map { it.status })
        val text = dir.resolve("sources.yaml").readText()
        assertTrue(text.contains("status: neu") && text.contains("newVersion: 3.1.0"))
        assertFalse(text.contains("oldVersion"))

        val dir2 = root.resolve("runs/r2").also { it.createDirectories() }
        dir2.resolve("scope.yaml").writeText("sources:\n  - {id: x, url: \"http://127.0.0.1:1/x\"}\n")
        assertThrows<IllegalArgumentException> { SourcesCheck.run(root, "r2", checker()) }
        assertFalse(dir2.resolve("sources.yaml").exists())
        assertThrows<IllegalArgumentException> { SourcesCheck.run(root, "../r1", checker()) }
    }
}
