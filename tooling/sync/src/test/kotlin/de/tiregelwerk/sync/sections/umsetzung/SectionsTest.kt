package de.tiregelwerk.sync.sections.umsetzung

import com.fasterxml.jackson.module.kotlin.readValue
import com.sun.net.httpserver.HttpServer
import de.tiregelwerk.sync.gemeinsam.umsetzung.Fetcher
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourcesChecker
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.file.Path
import java.time.Duration
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SectionsTest {
    @TempDir
    lateinit var root: Path

    private val html =
        """<html><head><title>gemSpec_KT_V3.1.0</title></head><body>
        <nav><h2>3 Nur Navigation</h2><a href="#1">1 Einordnung</a></nav>
        <main>
        <h1 id="Dokumentinformationen">Dokumentinformationen</h1><p>Vorspann, gehört zu keinem Abschnitt.</p>
        <h1 id="Inhaltsverzeichnis">Inhaltsverzeichnis</h1><ul><li><a href="#1">1 Einordnung</a></li></ul>
        <h2 id="1">1 Einordnung des Dokumentes</h2>
        <h3 id="1.1">1.1 Zielsetzung</h3><p>Das Dokument legt <b>Anforderungen</b> fest.</p><p>Zweiter&nbsp;Absatz.</p>
        <h3 id="1.2">1.2 Zielgruppe</h3>
        <h2 id="2">2 Architektur</h2><p>Text vor den Unterabschnitten.</p>
        <h3 id="2.1">2.1 Anschlussarten</h3>
        <table><tr><td>A_1</td><td>MUSS</td></tr></table>
        <h4 id="2.1.1">2.1.1 Details</h4><p>Detailtext.</p>
        <h2 id="Anhang A">Anhang A Verzeichnisse</h2><p>Abkürzungen.</p>
        </main><footer><p>Fußzeile</p></footer></body></html>"""

    private fun pdf() =
        pdfOf(
            listOf(
                listOf("Inhaltsverzeichnis", "1 Einordnung ........ 2", "2 Architektur ........ 3"),
                listOf("1 Einordnung", "Text zur Einordnung.", "1.1 Zielsetzung", "Zieltext Zeile eins.", "Zieltext Zeile zwei."),
                listOf(
                    "2 Architektur",
                    "Text zur Architektur.",
                    "3 Leer",
                    "3.1 Unterpunkt",
                    "Unterpunkt-Text.",
                    "Bestellung 5 Stück bis morgen",
                ),
            ),
        )

    private fun pdfOf(pages: List<List<String>>): ByteArray {
        val doc = PDDocument()
        val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
        for (lines in pages) {
            val page = PDPage().also { doc.addPage(it) }
            PDPageContentStream(doc, page).use { cs ->
                cs.beginText()
                cs.setFont(font, 11f)
                cs.setLeading(14f)
                cs.newLineAtOffset(50f, 750f)
                lines.forEach {
                    cs.showText(it)
                    cs.newLine()
                }
                cs.endText()
            }
        }
        return ByteArrayOutputStream().also { doc.save(it) }.also { doc.close() }.toByteArray()
    }

    @Test
    fun `HTML wird nach Überschriften-Nummern zerlegt, ohne Navigation, Vorspann und Fuß`() {
        val s = Sectioner.fromHtml(html)
        assertEquals(listOf("1.1", "2", "2.1", "2.1.1", "Anhang A"), s.map { it.number })
        assertEquals("Zielsetzung", s[0].title)
        assertEquals("Das Dokument legt Anforderungen fest.\nZweiter Absatz.", s[0].text)
        assertEquals("1.1", s[0].anchor)
        assertEquals("Text vor den Unterabschnitten.", s[1].text)
        assertEquals("A_1 MUSS", s[2].text)
        assertEquals("Abkürzungen.", s[4].text)
        assertTrue(s.none { it.text.contains("Fußzeile") || it.text.contains("Vorspann") || it.number == "3" })
    }

    @Test
    fun `HTML keine leeren Abschnitte`() {
        val s = Sectioner.fromHtml(html)
        assertTrue(s.none { it.text.isBlank() })
        assertTrue(s.none { it.number == "1" || it.number == "1.2" })
    }

    @Test
    fun `PDF wird zerlegt, Inhaltsverzeichnis-Zeilen mit Punktlinien sind keine Überschriften`() {
        val s = Sectioner.fromPdf(pdf())
        assertEquals(listOf("1", "1.1", "2", "3.1"), s.map { it.number })
        assertEquals("Text zur Einordnung.", s[0].text)
        assertEquals("Zieltext Zeile eins.\nZieltext Zeile zwei.", s[1].text)
        assertEquals(listOf(2, 2, 3, 3), s.map { it.page })
        assertNull(s[0].anchor)
        assertTrue(s[3].text.contains("Bestellung 5 Stück bis morgen"), "Zeile mit Zahl vorn ohne Großbuchstaben bleibt Text")
        assertTrue(s.none { it.text.isBlank() })
    }

    @Test
    fun `PDF-Abschnitt über zwei Seiten merkt sich, wo die zweite Seite beginnt`() {
        val s = Sectioner.fromPdf(pdfOf(listOf(listOf("1 Erster", "Seite eins."), listOf("Seite zwei, Zeile a.", "Zeile b."))))
        assertEquals("Seite eins.\nSeite zwei, Zeile a.\nZeile b.", s.single().text)
        assertEquals(listOf(PageStart(1, 0), PageStart(2, "Seite eins.\n".length)), s.single().pageStarts)
    }

    @Test
    fun `PDF Überschriften-Nummer gilt nur einmal`() {
        val doc = PDDocument()
        val page = PDPage().also { doc.addPage(it) }
        PDPageContentStream(doc, page).use { cs ->
            cs.beginText()
            cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 11f)
            cs.setLeading(14f)
            cs.newLineAtOffset(50f, 750f)
            listOf("1 Erster", "Text.", "1 Erster", "Wiederholung.").forEach {
                cs.showText(it)
                cs.newLine()
            }
            cs.endText()
        }
        val bytes = ByteArrayOutputStream().also { doc.save(it) }.toByteArray().also { doc.close() }
        assertEquals(listOf("Text.\n1 Erster\nWiederholung."), Sectioner.fromPdf(bytes).map { it.text })
    }

    private lateinit var server: HttpServer

    @BeforeEach
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        fun serve(
            path: String,
            type: String,
            body: ByteArray,
        ) = server.createContext(path) {
            it.responseHeaders.add("Content-Type", type)
            it.sendResponseHeaders(200, body.size.toLong())
            it.responseBody.use { s -> s.write(body) }
        }
        serve("/kt/", "text/html; charset=utf-8", html.toByteArray())
        serve("/doc.pdf", "application/pdf", pdf())
        serve(
            "/verz/",
            "text/html",
            "<html><body><h1>1 Einleitung</h1><p>Text.</p><h1>2 Abbildungsverzeichnis</h1><p>Abbildung 1</p></body></html>".toByteArray(),
        )
        serve("/bild.png", "image/png", byteArrayOf(1, 2, 3))
        serve("/leer/", "text/html", "<html><body><p>Nichts Nummeriertes</p></body></html>".toByteArray())
        server.start()
    }

    @AfterEach
    fun stop() = server.stop(0)

    private fun fetcher() = Fetcher(setOf("localhost"), setOf("http"), Duration.ofSeconds(5))

    private fun sources(vararg entries: Triple<String, String, String>) {
        val port = server.address.port
        val dir = root.resolve("runs/r1").also { it.createDirectories() }
        dir.resolve("sources.yaml").writeText(
            "sources:\n" +
                entries.joinToString("") { (id, path, status) ->
                    "  - {id: $id, url: \"http://localhost:$port$path\", resolvedUrl: \"http://localhost:$port$path\", " +
                        "newVersion: \"3.1.0\", retrieved: \"2026-12-07\", status: $status}\n"
                },
        )
    }

    @Test
    fun `im Modus korrektur werden auch unveränderte Quellen zerlegt, unklare nicht`() {
        sources(
            Triple("gemSpec_KT", "/kt/", "geändert"),
            Triple("gemSpec_X", "/kt/", "unverändert"),
            Triple("gemSpec_U", "/kt/", "unklar"),
        )
        root.resolve("runs/r1/scope.yaml").writeText("mode: korrektur\n")
        assertEquals(mapOf("gemSpec_KT" to 5, "gemSpec_X" to 5), SectionsRunner.run(root, "r1", fetcher()))
        root.resolve("runs/r1/scope.yaml").writeText("mode: spec\n")
        assertEquals(mapOf("gemSpec_KT" to 5), SectionsRunner.run(root, "r1", fetcher()))
    }

    @Test
    fun `run schreibt Abschnittsdateien und toc yaml, nur für neu und geändert`() {
        sources(
            Triple("gemSpec_KT", "/kt/", "neu"),
            Triple("gemSpec_PDF", "/doc.pdf", "geändert"),
            Triple("gemSpec_X", "/kt/", "unverändert"),
        )
        val result = SectionsRunner.run(root, "r1", fetcher())
        assertEquals(mapOf("gemSpec_KT" to 5, "gemSpec_PDF" to 4), result)
        val kt = root.resolve("runs/r1/text/gemSpec_KT")
        assertEquals("Das Dokument legt Anforderungen fest.\nZweiter Absatz.\n", kt.resolve("1.1.txt").readText())
        assertTrue(kt.resolve("Anhang_A.txt").exists())
        val toc = RunFiles.yaml.readValue<Map<String, Any?>>(kt.resolve("toc.yaml").toFile())
        assertEquals("gemSpec_KT", toc["source"])
        assertEquals("3.1.0", toc["version"])
        val entries = (toc["sections"] as List<*>).map { it as Map<*, *> }
        assertEquals(listOf("1.1", "2", "2.1", "2.1.1", "Anhang A"), entries.map { it["number"] })
        assertEquals(
            entries.map {
                kt
                    .resolve(it["file"] as String)
                    .readText()
                    .trimEnd()
                    .length
            },
            entries.map { it["chars"] },
        )
        assertEquals("1.1", entries[0]["anchor"])
        val pdfToc = RunFiles.yaml.readValue<Map<String, Any?>>(root.resolve("runs/r1/text/gemSpec_PDF/toc.yaml").toFile())
        assertEquals(listOf(2, 2, 3, 3), (pdfToc["sections"] as List<*>).map { (it as Map<*, *>)["page"] })
        assertFalse(root.resolve("runs/r1/text/gemSpec_X").exists())
    }

    private fun raw(
        name: String,
        body: String,
    ) = root
        .resolve("runs/r1/raw")
        .also { it.createDirectories() }
        .resolve(name)
        .also { it.writeText(body) }

    @Test
    fun `run liest die geladene Quelle aus raw statt sie erneut abzurufen`() {
        sources(Triple("gemSpec_KT", "/kt/", "neu"))
        val sha = SourcesChecker.hashOf(html.toByteArray(), true)
        root.resolve("runs/r1/sources.yaml").let { it.writeText(it.readText().replace("status: neu", "sha256: $sha, status: neu")) }
        raw("gemSpec_KT.html", html)
        server.stop(0)
        assertEquals(mapOf("gemSpec_KT" to 5), SectionsRunner.run(root, "r1", fetcher()))
    }

    private fun withSha(sha: String) {
        val file = root.resolve("runs/r1/sources.yaml")
        val text = file.readText()
        assertTrue("status: neu" in text, "Fixture erwartet status neu")
        file.writeText(text.replace("status: neu", "sha256: $sha, status: neu"))
    }

    @Test
    fun `raw mit abweichendem Hash wird abgelehnt, mit Meldung`() {
        sources(Triple("gemSpec_KT", "/kt/", "neu"))
        withSha("abc")
        raw("gemSpec_KT.html", html)
        val e = assertThrows<java.io.IOException> { SectionsRunner.run(root, "r1", fetcher()) }
        assertTrue("passt nicht zum Hash" in e.message!!, e.message)
    }

    @Test
    fun `raw als PDF wird über die rohen Bytes geprüft und zerlegt`() {
        sources(Triple("gemSpec_PDF", "/doc.pdf", "neu"))
        val bytes = pdf()
        withSha(SourcesChecker.hashOf(bytes, false))
        root.resolve("runs/r1/raw").createDirectories()
        root.resolve("runs/r1/raw/gemSpec_PDF.pdf").writeBytes(bytes)
        server.stop(0)
        assertEquals(mapOf("gemSpec_PDF" to 4), SectionsRunner.run(root, "r1", fetcher()))
        val toc = RunFiles.yaml.readValue<Map<String, Any?>>(root.resolve("runs/r1/text/gemSpec_PDF/toc.yaml").toFile())
        assertEquals(listOf(2, 2, 3, 3), (toc["sections"] as List<*>).map { (it as Map<*, *>)["page"] })
    }

    @Test
    fun `liegen html und pdf in raw, gilt die html-Datei`() {
        sources(Triple("gemSpec_KT", "/kt/", "neu"))
        withSha(SourcesChecker.hashOf(html.toByteArray(), true))
        raw("gemSpec_KT.html", html)
        raw("gemSpec_KT.pdf", "kein PDF")
        server.stop(0)
        assertEquals(mapOf("gemSpec_KT" to 5), SectionsRunner.run(root, "r1", fetcher()))
    }

    @Test
    fun `skip steht in toc yaml nur beim Verzeichnis`() {
        sources(Triple("gemSpec_V", "/verz/", "neu"))
        SectionsRunner.run(root, "r1", fetcher())
        val toc = RunFiles.yaml.readValue<Map<String, Any?>>(root.resolve("runs/r1/text/gemSpec_V/toc.yaml").toFile())
        val entries = (toc["sections"] as List<*>).map { it as Map<*, *> }
        assertEquals(listOf("1", "2"), entries.map { it["number"] })
        assertNull(entries[0]["skip"])
        assertEquals("Verzeichnis ohne Anforderungen", entries[1]["skip"])
    }

    @Test
    fun `raw ohne Hash in sources yaml wird nicht genutzt, die Quelle wird abgerufen`() {
        sources(Triple("gemSpec_KT", "/kt/", "neu"))
        raw("gemSpec_KT.html", "<html><body><h1>1 Kaputt</h1><p>x</p></body></html>")
        assertEquals(mapOf("gemSpec_KT" to 5), SectionsRunner.run(root, "r1", fetcher()))
    }

    @Test
    fun `Verzeichnisse ohne Anforderungen werden in toc als übersprungen markiert`() {
        assertEquals("Verzeichnis ohne Anforderungen", Sectioner.skipReason("Abbildungsverzeichnis", 0))
        assertEquals("Verzeichnis ohne Anforderungen", Sectioner.skipReason("Referenzierte Dokumente", 0))
        assertEquals("Verzeichnis ohne Anforderungen", Sectioner.skipReason("  tabellenverzeichnis ", 0))
        assertEquals("Verzeichnis ohne Anforderungen", Sectioner.skipReason("Literaturverzeichnis", 0))
        assertEquals("Verzeichnis ohne Anforderungen", Sectioner.skipReason("Dokumentenhistorie", 0))
        assertEquals("Verzeichnis ohne Anforderungen", Sectioner.skipReason("Referenzierte Dokumente und Normen", 0))
        assertNull(Sectioner.skipReason("Referenzierte Dokumentenformate", 0), "Wortgrenze")
        assertNull(Sectioner.skipReason("Abbildungsverzeichnis", 2))
        assertNull(Sectioner.skipReason("Glossar", 0))
        assertNull(Sectioner.skipReason("Abkürzungen", 0))
    }

    @Test
    fun `erneuter Lauf entfernt Reste früherer Abschnittsdateien`() {
        sources(Triple("gemSpec_KT", "/kt/", "neu"))
        val old =
            root
                .resolve("runs/r1/text/gemSpec_KT")
                .also { it.createDirectories() }
                .resolve("9.9.txt")
                .also { it.writeText("alt") }
        SectionsRunner.run(root, "r1", fetcher())
        assertFalse(old.exists())
    }

    @Test
    fun `weder HTML noch PDF, kein Abschnitt, ungültige Quellen-ID und Lauf-ID werden abgelehnt`() {
        sources(Triple("gemSpec_B", "/bild.png", "neu"))
        assertThrows<java.io.IOException> { SectionsRunner.run(root, "r1", fetcher()) }
        sources(Triple("gemSpec_L", "/leer/", "neu"))
        assertThrows<IllegalArgumentException> { SectionsRunner.run(root, "r1", fetcher()) }
        sources(Triple("..", "/kt/", "neu"))
        assertThrows<IllegalArgumentException> { SectionsRunner.run(root, "r1", fetcher()) }
        assertThrows<IllegalArgumentException> { SectionsRunner.run(root, "../r1", fetcher()) }
    }
}
