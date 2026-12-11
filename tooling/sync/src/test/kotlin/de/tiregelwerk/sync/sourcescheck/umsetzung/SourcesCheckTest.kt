package de.tiregelwerk.sync.sourcescheck.umsetzung

import com.sun.net.httpserver.HttpServer
import de.tiregelwerk.sync.gemeinsam.umsetzung.Fetcher
import de.tiregelwerk.sync.gemeinsam.umsetzung.sha256Hex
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
import kotlin.io.path.readBytes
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
        serve("/leer/gemSpec_L_V1.0.0", "text/html", "<html><body><nav>Menü</nav></body></html>".toByteArray())
        serve("/titel/", "text/html", html("gemSpec_X Version 2.0.1"))
        serve("/doc.pdf", "application/pdf", byteArrayOf(1, 2, 3))
        serve("/p/gemSpec_P_V1.0.0", "application/pdf", "%PDF-1.7 Inhalt".toByteArray())
        serve("/t/gemSpec_T_V1.0.0", "text/plain", "nur Text".toByteArray())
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
        SourcesChecker(setOf("localhost"), setOf("http"), Duration.ofSeconds(5), maxBytes, retryPause = Duration.ZERO) {
            LocalDate.parse("2026-12-07")
        }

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
    fun `Weiterleitung auf nicht erlaubten Host ist je Quelle unklar`() {
        val r = check("/raus/")
        assertEquals("unklar", r.status)
        assertTrue(r.note!!.contains("Weiterleitung abgelehnt"))
        assertEquals(1, hits.get(), "Ziel darf nicht abgerufen werden")
    }

    @Test
    fun `Allowlist lässt nur genaue Hosts, Port 443 und keine Userinfo zu`() {
        val fetcher = Fetcher()

        fun allowed(url: String) = fetcher.isAllowed(java.net.URI.create(url))
        listOf("https://gematik.de/", "https://www.gematik.de/", "https://gemspec.gematik.de:443/x", "https://fachportal.gematik.de/")
            .forEach { assertTrue(allowed(it), it) }
        listOf("https://alt.gematik.de/", "https://gemspec.gematik.de:8443/", "https://u@gemspec.gematik.de/")
            .forEach { assertFalse(allowed(it), it) }
    }

    @Test
    fun `vorübergehende Fehler werden höchstens dreimal versucht, 404 nicht`() {
        val calls = mutableMapOf<String, Int>()

        fun answer(
            path: String,
            vararg statuses: Int,
        ) = server.createContext(path) {
            val n = calls.merge(path, 1, Int::plus)!!
            it.sendResponseHeaders(statuses[minOf(n, statuses.size) - 1], -1)
            it.close()
        }
        answer("/immer503/", 503)
        answer("/dann200/", 429, 200)
        answer("/weg/", 404)
        check("/immer503/")
        check("/dann200/")
        check("/weg/")
        assertEquals(mapOf("/immer503/" to 3, "/dann200/" to 2, "/weg/" to 1), calls)
    }

    @Test
    fun `zurückgehaltener Antwortkörper läuft in das Zeitlimit`() {
        val release = java.util.concurrent.CountDownLatch(1)
        // eigener Server mit Thread-Pool: hängende Anfragen dürfen die Wiederholungen nicht blockieren
        val slow = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val pool =
            java.util.concurrent.Executors
                .newCachedThreadPool()
        slow.executor = pool
        slow.createContext("/haengt/") {
            it.sendResponseHeaders(200, 10)
            it.responseBody.write(1)
            it.responseBody.flush()
            release.await()
            it.close()
        }
        slow.start()
        val fetcher = Fetcher(setOf("localhost"), setOf("http"), Duration.ofMillis(300), retryPause = Duration.ZERO)
        try {
            val error =
                org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                    Duration.ofSeconds(10),
                    org.junit.jupiter.api.function.ThrowingSupplier {
                        assertThrows<java.io.IOException> {
                            fetcher.fetch(
                                java.net.URI.create("http://localhost:${slow.address.port}/haengt/"),
                                "x",
                            )
                        }
                    },
                )
            assertTrue(error.message!!.contains("Zeitlimit"), error.message)
        } finally {
            release.countDown()
            slow.stop(0)
            pool.shutdown()
        }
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
    fun `der Hash hängt am Text, nicht am Markup, Leerraum oder an Stil und Skript`() {
        fun hash(html: String) = SourcesChecker.hashOf(html.toByteArray(), true)
        val old = "<html><body><h1>1 Titel</h1><p>Das Terminal MUSS <b>alpha</b> tun.</p><p>Zweiter Satz.</p></body></html>"
        val reissued =
            "<!doctype html><html><head><style>p{}</style><script>var t=1;</script></head><body><header>Kopf</header>\n" +
                "<h1>1   Titel</h1>\n<p>Das Terminal MUSS <strong>alpha</strong>\n tun.</p>\n<p>Zweiter Satz.</p><footer>Fuß</footer></body></html>"
        assertEquals(hash(old), hash(reissued))
        assertNotEquals(hash(old), hash(old.replace("alpha", "beta")))
        assertNotEquals(hash(old), hash(old.replace("MUSS", "SOLL")))
    }

    @Test
    fun `Störelemente im body, Kommentare und geschützte Leerzeichen ändern den Hash nicht`() {
        fun hash(html: String) = SourcesChecker.hashOf(html.toByteArray(), true)
        val plain = hash("<html><body><p>a b</p></body></html>")
        for (noise in listOf(
            "<nav>Menü</nav>",
            "<aside>Rand</aside>",
            "<script>var x=1</script>",
            "<style>p{}</style>",
            "<!-- c -->",
            "<footer>Fuß</footer>",
        )) {
            assertEquals(plain, hash("<html><body>$noise<p>a b</p></body></html>"), noise)
        }
        assertEquals(plain, hash("<html><body><p>a&nbsp;b</p></body></html>"))
        assertNotEquals(plain, hash("<html><body><p>a  c</p></body></html>"))
    }

    @Test
    fun `der Hash des Textes ist ein fester Wert`() {
        val html = "<html><body><h1>1 Titel</h1><p>Das Terminal MUSS alpha tun.</p></body></html>".toByteArray()
        assertEquals(SourcesChecker.hashOf(html, true), sha256Hex("1 Titel Das Terminal MUSS alpha tun.".toByteArray()))
    }

    @Test
    fun `eine Seite ohne sichtbaren Text ist unklar und kein fester Hash`() {
        val r = check("/leer/gemSpec_L_V1.0.0")
        assertEquals("unklar", r.status)
        assertEquals("Seite ohne sichtbaren Text", r.note)
        assertEquals(null, r.sha256)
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
        val raw = dir.resolve("raw/gemSpec_KT.html")
        assertEquals(results.single().sha256, SourcesChecker.hashOf(raw.readBytes(), true))

        val dir2 = root.resolve("runs/r2").also { it.createDirectories() }
        dir2.resolve("scope.yaml").writeText("sources:\n  - {id: x, url: \"http://127.0.0.1:1/x\"}\n")
        assertThrows<IllegalArgumentException> { SourcesCheck.run(root, "r2", checker()) }
        assertFalse(dir2.resolve("sources.yaml").exists())
        assertThrows<IllegalArgumentException> { SourcesCheck.run(root, "../r1", checker()) }
    }

    private fun runScope(vararg sources: Pair<String, String>): java.nio.file.Path {
        val dir = root.resolve("runs/r1").also { it.createDirectories() }
        dir.resolve("scope.yaml").writeText(
            "sources:\n" + sources.joinToString("") { (id, path) -> "  - {id: \"$id\", url: \"$base$path\"}\n" },
        )
        SourcesCheck.run(root, "r1", checker())
        return dir
    }

    @Test
    fun `run legt ein PDF mit den rohen Bytes in raw ab, nicht als html`() {
        val dir = runScope("gemSpec_P" to "/p/gemSpec_P_V1.0.0")
        val bytes = dir.resolve("raw/gemSpec_P.pdf").readBytes()
        assertEquals("%PDF-1.7 Inhalt", String(bytes))
        assertFalse(dir.resolve("raw/gemSpec_P.html").exists())
        assertTrue(dir.resolve("sources.yaml").readText().contains(SourcesChecker.hashOf(bytes, false)))
    }

    @Test
    fun `run löscht alte raw-Dateien und schreibt nichts für unklare oder weder HTML noch PDF`() {
        val dir = root.resolve("runs/r1/raw").also { it.createDirectories() }
        dir.resolve("alt.html").writeText("alt")
        runScope("gemSpec_U" to "/versionslos/", "gemSpec_T" to "/t/gemSpec_T_V1.0.0")
        assertFalse(dir.resolve("alt.html").exists())
        assertFalse(dir.resolve("gemSpec_U.html").exists(), "ohne Version unklar, nichts geschrieben")
        assertFalse(dir.resolve("gemSpec_T.html").exists() || dir.resolve("gemSpec_T.pdf").exists())
    }

    @Test
    fun `eine ungültige Quellen-ID schreibt nichts außerhalb von raw`() {
        assertThrows<IllegalArgumentException> { runScope("../x" to "/p/gemSpec_P_V1.0.0") }
        assertFalse(root.resolve("runs/r1/x.pdf").exists() || root.resolve("runs/x.pdf").exists())
    }
}
