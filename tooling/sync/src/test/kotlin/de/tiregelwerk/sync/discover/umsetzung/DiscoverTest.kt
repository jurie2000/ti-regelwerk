package de.tiregelwerk.sync.discover.umsetzung

import com.sun.net.httpserver.HttpServer
import de.tiregelwerk.sync.gemeinsam.umsetzung.Fetcher
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.net.InetSocketAddress
import java.nio.file.Path
import java.time.Duration
import java.util.Collections
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiscoverTest {
    @TempDir
    lateinit var root: Path

    private lateinit var server: HttpServer
    private val requested = Collections.synchronizedList(mutableListOf<String>())
    private val base get() = "http://localhost:${server.address.port}"

    private fun serve(
        path: String,
        body: String,
    ) = server.createContext(path) {
        requested += it.requestURI.path
        val bytes = body.toByteArray()
        it.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        it.sendResponseHeaders(200, bytes.size.toLong())
        it.responseBody.use { s -> s.write(bytes) }
    }

    @BeforeEach
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        serve(
            "/docs/gemSpec/",
            """<html><body>
            <nav><a href="/docs/gemSpec/gemSpec_NurNav/">gemSpec_NurNav</a></nav>
            <aside><a href="/docs/gemSpec/gemSpec_NurSeitenleiste/">x</a></aside>
            <a href="/docs/gemSpec/gemSpec_KT/">gemSpec_KT</a>
            <a href="gemSpec_Kon/">Konnektor <b>Spezifikation</b></a>
            <a href="/docs/gemSpec/gemSpec_KT/">gemSpec_KT</a>
            <a href="/docs/gemSpec/dummy_releases/">dummy_releases</a>
            <a href="/prereleases/Draft_X/">Vorab</a>
            <a href="https://evil.example/docs/gemSpec/gemSpec_Fremd/">gemSpec_Fremd</a>
            <a href="mailto:kontakt@example.org">Kontakt</a>
            <a href="javascript:void(0)">Skript</a>
            <a href="/docs/gemSpec/ung ültig/">Kaputt</a>
            <a href="javascript://localhost/docs/gemSpec/gemSpec_Js/">gemSpec_Js</a>
            <a href="//evil.example/docs/gemSpec/gemSpec_ProtRel/">gemSpec_ProtRel</a>
            <a href="http://localhost@evil.example/docs/gemSpec/gemSpec_UserInfo/">gemSpec_UserInfo</a>
            </body></html>""",
        )
        serve("/docs/gemProdT/", """<html><body><a href="/docs/gemProdT/gemProdT_Kon_PTV7/">gemProdT_Kon_PTV7</a></body></html>""")
        serve(
            "/docs/gemSpec/gemSpec_KT/",
            """<html><body>Versionen 3.17.1 Latest
            <a href="/docs/gemSpec/gemSpec_KT/gemSpec_KT_V3.9.0/">3.9.0</a>
            <a href="/docs/gemSpec/gemSpec_KT/gemSpec_KT_V3.17.1/">3.17.1</a>
            <a href="/docs/gemSpec/gemSpec_KT/gemSpec_KT_V3.10.0/">3.10.0</a>
            <a href="/docs/gem Spec/gemSpec_KT/gemSpec_KT_V9.9.9/">kaputt</a>
            </body></html>""",
        )
        serve(
            "/docs/gemSpec/gemSpec_Kon/",
            """<html><body><a href="/docs/gemSpec/gemSpec_Kon/gemSpec_Kon_V5.0.0/">5.0.0</a></body></html>""",
        )
        server.start()
    }

    @AfterEach
    fun stop() = server.stop(0)

    private fun discoverer() = Discoverer(Fetcher(setOf("localhost"), setOf("http"), Duration.ofSeconds(5)))

    private fun pages() = listOf(EntryPage("$base/docs/gemSpec/", "spezifikation"), EntryPage("$base/docs/gemProdT/", "steckbrief"))

    @Test
    fun `Katalog enthält alle Dokumentseiten beider Einstiegsseiten, einmal je URL`() {
        val catalog = discoverer().discover(pages(), emptyList())
        assertEquals(
            listOf("gemSpec_KT", "Konnektor Spezifikation", "gemProdT_Kon_PTV7"),
            catalog.map { it.title },
        )
        assertEquals(listOf("gemSpec", "gemSpec", "gemProdT"), catalog.map { it.docType })
        assertEquals(listOf("$base/docs/gemSpec/", "$base/docs/gemSpec/", "$base/docs/gemProdT/"), catalog.map { it.foundOn })
    }

    @Test
    fun `Navigation, Seitenleiste, Fremdhosts und Nicht-Dokumente fehlen im Katalog`() {
        val urls = discoverer().discover(pages(), emptyList()).map { it.url }
        assertTrue(
            urls.none {
                it.contains("NurNav") ||
                    it.contains("Seitenleiste") ||
                    it.contains("evil") ||
                    it.contains("dummy") ||
                    it.contains("gemSpec_Js") ||
                    it.contains("ProtRel") ||
                    it.contains("UserInfo")
            },
        )
        assertTrue(urls.all { it.startsWith(base) })
    }

    @Test
    fun `Version wird nur für Treffer der Hinweise aufgelöst, als höchste Version und mit versionierter URL`() {
        val catalog = discoverer().discover(pages(), listOf("gemSpec_KT"))
        val kt = catalog.first { it.title == "gemSpec_KT" }
        assertEquals("3.17.1", kt.version)
        assertEquals("$base/docs/gemSpec/gemSpec_KT/gemSpec_KT_V3.17.1/", kt.url)
        assertTrue(catalog.filter { it !== kt }.all { it.version == null })
        assertEquals(listOf(kt), catalog.filter { it.hit }, "nur Treffer der Hinweise sind hit")
        assertFalse(requested.any { it.contains("gemSpec_Kon") }, "Dokumentseite ohne Treffer darf nicht abgerufen werden")
    }

    @Test
    fun `Treffer auch nur über die URL und großgeschrieben, leere Hinweise treffen nichts`() {
        val byUrl = discoverer().discover(pages(), listOf("GEMSPEC_KON"))
        assertEquals(
            listOf("gemSpec_Kon"),
            byUrl.filter { it.hit }.map { it.url.substringAfterLast("/docs/gemSpec/").substringBefore('/') },
        )
        assertTrue(byUrl.single { it.hit }.title.startsWith("Konnektor"), "Titel enthält den Hinweis nicht, nur die URL")
        assertTrue(discoverer().discover(pages(), listOf("", "  ")).none { it.hit })
    }

    @Test
    fun `der Host zählt nicht als Treffer`() {
        assertTrue(discoverer().discover(pages(), listOf("localhost")).none { it.hit }, "der Host steht in jeder URL")
    }

    /** Katalog mit [total] Dokumenten, von denen [matching] den Namensanfang `gemSpec_Breit` tragen; liefert die Warnungen. */
    private fun broad(
        total: Int,
        matching: Int,
        d: Discoverer = discoverer(),
    ): List<String> {
        val links =
            (1..total).joinToString("") { n ->
                val name = if (n <= matching) "gemSpec_Breit$n" else "gemSpec_Andere$n"
                """<a href="/docs/gemSpec/$name/">$name</a>"""
            }
        serve("/breit-$total-$matching/", "<html><body>$links</body></html>")
        d.discover(listOf(EntryPage("$base/breit-$total-$matching/", "spezifikation")), listOf("gemSpec_Breit"))
        return d.broadHints
    }

    @Test
    fun `ein Stichwort für mehr als die Hälfte des Katalogs wird gemeldet, genau die Hälfte und kleine Kataloge nicht`() {
        assertEquals(emptyList(), broad(total = 10, matching = 5), "genau die Hälfte")
        assertEquals(listOf("'gemspec_breit' trifft 6 von 10 Einträgen"), broad(total = 10, matching = 6))
        assertEquals(emptyList(), broad(total = 9, matching = 9), "unter 10 Einträgen")
    }

    @Test
    fun `broadHints gilt je discover-Aufruf`() {
        val d = discoverer()
        assertEquals(1, broad(total = 12, matching = 12, d = d).size)
        d.discover(pages(), listOf("gemSpec_KT"))
        assertEquals(emptyList(), d.broadHints, "der zweite Aufruf setzt die Liste zurück")
    }

    @Test
    fun `Hinweis passt auch auf den Titel, Groß- und Kleinschreibung egal`() {
        val kon = discoverer().discover(pages(), listOf("KONNEKTOR")).first { it.title.startsWith("Konnektor") }
        assertEquals("5.0.0", kon.version)
    }

    @Test
    fun `fehlende Dokumentseite lässt die Version leer, der Katalog bleibt vollständig`() {
        server.removeContext("/docs/gemSpec/gemSpec_KT/")
        val catalog = discoverer().discover(pages(), listOf("gemSpec_KT"))
        assertEquals(3, catalog.size)
        val kt = catalog.first { it.title == "gemSpec_KT" }
        assertNull(kt.version)
        assertTrue(kt.hit, "auch ohne Version bleibt der Treffer ein Treffer")
    }

    @Test
    fun `fehlgeschlagener Abruf und Dokumentseite ohne Versionslink werden mit Titel, URL und Ursache gemeldet`() {
        server.removeContext("/docs/gemSpec/gemSpec_KT/")
        server.createContext("/docs/gemSpec/gemSpec_KT/") {
            it.sendResponseHeaders(404, -1)
            it.close()
        }
        server.removeContext("/docs/gemSpec/gemSpec_Kon/")
        serve("/docs/gemSpec/gemSpec_Kon/", "<html><body>keine Versionen</body></html>")
        val d = discoverer()
        val catalog = d.discover(pages(), listOf("gemSpec_KT", "Konnektor"))
        assertEquals(3, catalog.size)
        assertEquals(
            listOf(
                "gemSpec_KT ($base/docs/gemSpec/gemSpec_KT/): HTTP 404",
                "Konnektor Spezifikation ($base/docs/gemSpec/gemSpec_Kon/): kein gültiger Versionslink auf der Dokumentseite",
            ),
            d.unresolvedVersions,
        )
    }

    @Test
    fun `unresolvedVersions gilt je discover-Aufruf und nennt nur versuchte Auflösungen`() {
        server.removeContext("/docs/gemSpec/gemSpec_KT/")
        val d = discoverer()
        d.discover(pages(), listOf("gemSpec_KT"))
        assertEquals(1, d.unresolvedVersions.size)
        d.discover(pages(), listOf("Konnektor"))
        assertEquals(emptyList(), d.unresolvedVersions)
    }

    @Test
    fun `ungültige Links werden übersprungen und in skippedLinks gemeldet, opake Links nicht`() {
        val d = discoverer()
        d.discover(pages(), listOf("gemSpec_KT"))
        assertEquals(
            listOf(
                "/docs/gemSpec/ung ültig/ auf $base/docs/gemSpec/",
                "/docs/gem Spec/gemSpec_KT/gemSpec_KT_V9.9.9/ auf $base/docs/gemSpec/gemSpec_KT/",
            ),
            d.skippedLinks,
        )
    }

    @Test
    fun `fetch lehnt die Start-URL auf nicht erlaubtem Host ohne Abruf ab`() {
        val fetcher = Fetcher(setOf("localhost"), setOf("http"), Duration.ofSeconds(5))
        assertThrows<IllegalArgumentException> { fetcher.fetch(java.net.URI.create("http://127.0.0.1:${server.address.port}/docs/"), "x") }
        assertTrue(requested.isEmpty())
    }

    @Test
    fun `Einstiegsseite auf nicht erlaubtem Host wird ohne Abruf abgelehnt`() {
        val bad = EntryPage("http://127.0.0.1:${server.address.port}/docs/gemSpec/", "spezifikation")
        assertThrows<IllegalArgumentException> { discoverer().discover(listOf(pages().first(), bad), emptyList()) }
        assertTrue(requested.isEmpty())
    }

    @Test
    fun `scope-Prüfung lässt nur Katalog-URLs oder URLs aus dem Auftrag zu`() {
        val catalog = discoverer().discover(pages(), listOf("gemSpec_KT"))
        Catalog.requireListed("$base/docs/gemSpec/gemSpec_KT/gemSpec_KT_V3.17.1/", catalog)
        Catalog.requireListed("$base/docs/gemProdT/gemProdT_Kon_PTV7", catalog)
        val fremd = "https://gemspec.gematik.de/docs/gemSpec/gemSpec_Anderes/"
        assertThrows<IllegalArgumentException> { Catalog.requireListed(fremd, catalog) }
        assertThrows<IllegalArgumentException> { Catalog.requireListed(fremd, catalog, "bitte gemSpec_Anderes prüfen") }
        Catalog.requireListed(fremd, catalog, "Bitte $fremd prüfen")
    }

    @Test
    fun `run liest den Auftrag und die Regeln und schreibt catalog yaml`() {
        val dir = root.resolve("runs/r1").also { it.createDirectories() }
        dir.resolve("auftrag.yaml").writeText("mode: neu\nkeywords: [Kartenterminal]\nsourceHints: [gemSpec_KT]\nquestion: null\n")
        root.resolve("rules").createDirectories()
        root.resolve("rules/discover.yaml").writeText(
            "entryPages:\n  - {url: \"$base/docs/gemSpec/\", art: spezifikation}\n",
        )
        val entries = Discover.run(root, "r1", discoverer())!!
        assertEquals(2, entries.size)
        val text = dir.resolve("catalog.yaml").readText()
        assertTrue(text.contains("version: 3.17.1") && text.contains("docType: gemSpec") && text.contains("foundOn: $base/docs/gemSpec/"))
        assertThrows<IllegalArgumentException> { Discover.run(root, "../r1", discoverer()) }
    }

    @Test
    fun `run ruft in spec und korrektur nichts ab und schreibt keinen Katalog`() {
        val dir = root.resolve("runs/r1").also { it.createDirectories() }
        root.resolve("rules").createDirectories()
        root.resolve("rules/discover.yaml").writeText("entryPages:\n  - {url: \"$base/docs/gemSpec/\", art: spezifikation}\n")
        listOf("spec", "korrektur").forEach { mode ->
            dir.resolve("auftrag.yaml").writeText("mode: $mode\nkeywords: [Kartenterminal]\nsourceHints: [gemSpec_KT]\n")
            assertNull(Discover.run(root, "r1", discoverer()))
            assertFalse(dir.resolve("catalog.yaml").exists(), mode)
            assertTrue(requested.isEmpty(), "kein Abruf in $mode")
        }
    }

    @Test
    fun `run lehnt fehlenden oder unbekannten mode ab, statt den Katalog still abzuschalten`() {
        val dir = root.resolve("runs/r1").also { it.createDirectories() }
        listOf("keywords: [x]\n", "mode: null\n", "mode: Neu\n", "mode: foo\n").forEach { body ->
            dir.resolve("auftrag.yaml").writeText(body)
            val e = assertThrows<IllegalArgumentException> { Discover.run(root, "r1", discoverer()) }
            assertTrue("mode muss neu, spec oder korrektur sein" in e.message.orEmpty(), body)
        }
        assertTrue(requested.isEmpty())
    }

    @Test
    fun `mitgelieferte Regeln nennen nur erlaubte Hosts`() {
        val rules = RunFiles.yaml.readValue(Path.of("../../rules/discover.yaml").toFile(), DiscoverRules::class.java)
        assertTrue(rules.entryPages.isNotEmpty())
        val fetcher = Fetcher()
        assertTrue(rules.entryPages.all { fetcher.isAllowed(java.net.URI.create(it.url)) })
    }
}
