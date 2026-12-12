package de.tiregelwerk.sync.verify.umsetzung

import de.tiregelwerk.sync.sections.umsetzung.PageStart
import de.tiregelwerk.sync.sections.umsetzung.TocEntry
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocateTest {
    @TempDir
    lateinit var root: Path

    private val text =
        """
        [=>]
        TIP1-A_2971 - Über LAN-Netzwerk administrieren
        Das eHealth-Kartenterminal KANN Schnittstellen anbieten, die es ermöglichen.
        [<=]
        A_17225-01 - Pairing
        Siehe auch A_1111. Ein Terminal MUSS mit genau einem Konnek-
        tor gepairt sein. Es DARF NICHT mehrfach gepairt werden.
        [<=]
        Das Gerät MUSS z. B. ein „Konnektor“ nutzen.
        """.trimIndent()

    private fun found(quote: String) = Locate.find(text, quote)?.let { text.substring(it) }

    @Test
    fun `quoteFound liefert null, wenn es nichts zu prüfen gibt, sonst ob das Zitat im Abschnitt steht`() {
        val dir = root.resolve("text/gemSpec_KT").also { it.createDirectories() }
        assertNull(Locate.quoteFound(root, "gemSpec_KT", "1.1", "alpha"), "kein Inhaltsverzeichnis")
        dir.resolve("toc.yaml").writeText(
            "sections:\n  - {number: \"1.1\", title: T, chars: 5, file: s1.txt}\n  - {number: \"2\", title: T, chars: 5, file: ../x.txt}\n",
        )
        assertNull(Locate.quoteFound(root, "gemSpec_KT", "9.9", "alpha"), "Abschnitt nicht im Inhaltsverzeichnis")
        assertNull(Locate.quoteFound(root, "gemSpec_KT", "1.1", "alpha"), "Textdatei fehlt")
        assertNull(Locate.quoteFound(root, "gemSpec_KT", "2", "alpha"), "ungültiger Dateiname")
        assertNull(Locate.quoteFound(root, "../x", "1.1", "alpha"), "ungültige Quelle")
        dir.resolve("s1.txt").writeText("Das Termi-\nnal tut Alpha.")
        assertNull(Locate.quoteFound(root, "gemSpec_KT", "1.1", "  "), "leeres Zitat")
        assertEquals(true, Locate.quoteFound(root, "gemSpec_KT", "1.1", "alpha"))
        assertEquals(true, Locate.quoteFound(root, "gemSpec_KT", "1.1", "Terminal tut"), "Silbentrennung")
        assertEquals(false, Locate.quoteFound(root, "gemSpec_KT", "1.1", "beta"))
    }

    @Test
    fun `Zitat wird gefunden, tolerant bei Leerzeichen, Umbruch, Groß- und Kleinschreibung`() {
        assertEquals("Das eHealth-Kartenterminal KANN Schnittstellen", found("das  eHealth-Kartenterminal\nkann schnittstellen"))
        assertEquals("genau einem Konnek-\ntor gepairt", found("genau einem Konnektor gepairt"))
        assertEquals("„Konnektor“ nutzen", found("\"Konnektor\" nutzen"))
    }

    @Test
    fun `fehlendes oder leeres Zitat wird nicht gefunden`() {
        assertNull(found("eHealth Kartenterminal"), "Bindestrich ist kein Leerzeichen")
        assertNull(found("gibt es nicht"))
        assertNull(found("   "))
    }

    @Test
    fun `Anforderungs-ID ist die Kopfzeile davor, nicht ein Verweis im Text`() {
        val r = Locate.find(text, "genau einem Konnektor gepairt")!!
        assertEquals("A_17225-01", Locate.requirement(text, r))
        assertEquals("TIP1-A_2971", Locate.requirement(text, Locate.find(text, "Schnittstellen anbieten")!!))
        assertNull(Locate.requirement("Text ohne Kennung. Zitat hier.", Locate.find("Text ohne Kennung. Zitat hier.", "Zitat hier")!!))
    }

    @Test
    fun `Text nach der Endmarke gehört zu keiner Anforderung, Text im Block schon`() {
        val t = "A_1 - Eins\nDas Gerät MUSS A tun.\n[<=]\nHinweis zwischen den Blöcken.\nA_2 - Zwei\nDas Gerät SOLL B tun.\n[<=]"
        assertEquals("A_1", Locate.requirement(t, Locate.find(t, "MUSS A tun")!!))
        assertNull(Locate.requirement(t, Locate.find(t, "Hinweis zwischen den Blöcken")!!))
        assertEquals("A_2", Locate.requirement(t, Locate.find(t, "SOLL B tun")!!))
        val open = "A_1 - Eins\nOhne Endmarke gehört alles bis zur nächsten Kopfzeile dazu."
        assertEquals("A_1", Locate.requirement(open, Locate.find(open, "bis zur nächsten Kopfzeile")!!))
    }

    @Test
    fun `Schlüsselwort kommt aus dem Satz des Zitats`() {
        fun kw(q: String) = Locate.keyword(text, Locate.find(text, q)!!)
        assertEquals("KANN", kw("Schnittstellen anbieten"))
        assertEquals("MUSS", kw("genau einem Konnektor gepairt"))
        assertEquals("DARF NICHT", kw("mehrfach gepairt"))
        assertEquals("MUSS", kw("nutzen"), "z. B. beendet den Satz nicht")
        assertNull(kw("Über LAN-Netzwerk administrieren"))
    }

    @Test
    fun `Link bei HTML zeigt auf die Anforderung, sonst auf den Abschnittsanker`() {
        val entry = TocEntry("4.2.1", "Pairing", text.length, "4.2.1.txt", anchor = "4.2.1")
        val l =
            Locate.locator(
                entry,
                text,
                "genau einem Konnektor gepairt",
                "https://gemspec.gematik.de/docs/gemSpec/gemSpec_KT/gemSpec_KT_V3.17.1/",
            )!!
        assertEquals("https://gemspec.gematik.de/docs/gemSpec/gemSpec_KT/gemSpec_KT_V3.17.1/#A_17225-01", l.link)
        assertEquals(Locator("4.2.1", null, "4.2.1", "A_17225-01", "MUSS", l.link), l)
        val ohneId = Locate.locator(entry, "Nur Text hier.", "Nur Text", "https://x/doc/#alt")!!
        assertEquals("https://x/doc/#4.2.1", ohneId.link)
    }

    @Test
    fun `Link bei PDF nennt die Seite des Zitats`() {
        val entry = TocEntry("4.2", "T", 50, "4.2.txt", page = 40, pageStarts = listOf(PageStart(40, 0), PageStart(41, 20)))
        val t = "Erste Seite Text hier.\nZweite Seite: Zitat steht hier."
        assertEquals(41, Locate.locator(entry, t, "Zitat steht hier", "https://x/doc.pdf")!!.page)
        assertEquals("https://x/doc.pdf#page=41", Locate.locator(entry, t, "Zitat steht hier", "https://x/doc.pdf")!!.link)
        assertEquals("https://x/doc.pdf#page=40", Locate.locator(entry, t, "Erste Seite", "https://x/doc.pdf")!!.link)
        assertNull(Locate.locator(entry, t, "fehlt", "https://x/doc.pdf"))
    }

    private fun setup(candidates: String) {
        val dir = root.resolve("runs/r1").also { it.createDirectories() }
        dir.resolve("sources.yaml").writeText(
            "sources:\n  - {id: gemSpec_KT, url: \"https://gemspec.gematik.de/k/\", resolvedUrl: \"https://gemspec.gematik.de/k/\"," +
                " retrieved: \"2026-12-07\", status: neu}\n",
        )
        val text = root.resolve("runs/r1/text/gemSpec_KT").also { it.createDirectories() }
        text.resolve("4.2.1.txt").writeText(this.text + "\n")
        text.resolve("toc.yaml").writeText(
            "source: gemSpec_KT\nsections:\n  - {number: \"4.2.1\", title: Pairing, chars: 10, file: 4.2.1.txt, anchor: \"4.2.1\"}\n",
        )
        dir.resolve("candidates.yaml").writeText(candidates)
    }

    @Test
    fun `run schreibt located yaml mit Fundstelle und Gründen für nicht auffindbare Kandidaten`() {
        setup(
            """
            - {id: K-001, source: gemSpec_KT, section: "4.2.1", quote: "genau einem Konnektor gepairt", statement: egal, confidence: hoch, note: null}
            - {id: K-002, source: gemSpec_KT, section: "4.2.1", quote: "steht nirgends"}
            - {id: K-003, source: gemSpec_KT, section: "9.9", quote: "genau einem Konnektor gepairt"}
            - {id: K-004, source: gemSpec_X, section: "4.2.1", quote: "x"}
            - {id: K-005, source: "../x", section: "4.2.1", quote: "x"}
            """.trimIndent() + "\n",
        )
        val results = Locate.run(root, "r1")
        assertEquals(
            listOf("gefunden", "nicht_auffindbar", "nicht_auffindbar", "nicht_auffindbar", "nicht_auffindbar"),
            results.map { it.status },
        )
        assertEquals("A_17225-01", results[0].locator!!.requirement)
        assertEquals("https://gemspec.gematik.de/k/#A_17225-01", results[0].locator!!.link)
        assertTrue(results[1].reason!!.contains("Zitat nicht"))
        assertTrue(results[2].reason!!.contains("9.9"))
        assertTrue(results[3].reason!!.contains("gemSpec_X"))
        assertTrue(results[4].reason!!.contains("Ungültige Quellen-ID"))
        assertTrue(results.drop(1).all { it.locator == null })
        val out = root.resolve("runs/r1/located.yaml").readText()
        assertTrue(out.contains("status: gefunden") && out.contains("keyword: MUSS") && out.contains("section: 4.2.1"))
    }

    @Test
    fun `confidence ist hoch nur mit Anforderung und Schlüsselwort`() {
        val loc = Locator("1", requirement = "A_1", keyword = "MUSS")
        assertEquals("hoch", Locate.confidence(loc))
        assertEquals("mittel", Locate.confidence(loc.copy(keyword = null)))
        assertEquals("mittel", Locate.confidence(loc.copy(requirement = null)))
        assertEquals("mittel", Locate.confidence(null))
        val entry = TocEntry("4.2.1", "Pairing", text.length, "4.2.1.txt", anchor = "4.2.1")

        fun at(quote: String) = Locate.confidence(Locate.locator(entry, text, quote, "https://x/")!!)
        assertEquals("hoch", at("genau einem Konnektor gepairt"))
        assertEquals("mittel", at("Über LAN-Netzwerk administrieren"), "Anforderung ohne Schlüsselwort")
        val ohneId = Locate.locator(entry, "Das Gerät MUSS etwas tun.", "MUSS etwas tun", "https://x/")!!
        assertEquals("MUSS", ohneId.keyword)
        assertEquals("mittel", Locate.confidence(ohneId), "Schlüsselwort ohne Anforderung")
    }

    @Test
    fun `Warnung bei Semikolon oder sowie, sonst keine`() {
        assertEquals(listOf("mehrere Aussagen?"), Locate.warnings("A tut X; B tut Y."))
        assertEquals(listOf("mehrere Aussagen?"), Locate.warnings("A tut X sowie Y."))
        assertNull(Locate.warnings("A tut X und Y."))
        assertNull(Locate.warnings(null))
    }

    @Test
    fun `run schreibt confidence und warnings nach located yaml`() {
        setup(
            """
            - {id: K-001, source: gemSpec_KT, section: "4.2.1", quote: "genau einem Konnektor gepairt", statement: "A; B", confidence: mittel}
            - {id: K-002, source: gemSpec_KT, section: "4.2.1", quote: "steht nirgends", statement: "Eine Aussage."}
            """.trimIndent() + "\n",
        )
        val results = Locate.run(root, "r1")
        assertEquals("hoch", results[0].confidence)
        assertEquals(listOf("mehrere Aussagen?"), results[0].warnings)
        assertEquals("mittel", results[1].confidence)
        assertNull(results[1].warnings)
        val out = root.resolve("runs/r1/located.yaml").readText()
        assertTrue(out.contains("confidence: hoch") && out.contains("mehrere Aussagen?"))
        assertEquals(1, Regex("warnings").findAll(out).count(), "leere Warnungen werden nicht ausgegeben")
    }

    @Test
    fun `Zitat, das mehrfach vorkommt, wird erkannt`() {
        val t = "A_1 - Eins\nDas Gerät MUSS A tun.\nA_2 - Zwei\nDas Gerät MUSS B tun.\nEin Kon-\nnektor ist da. Ein Konnektor ist da."
        assertTrue(Locate.repeated(t, "Das Gerät MUSS"))
        assertFalse(Locate.repeated(t, "MUSS A tun"))
        assertTrue(Locate.repeated(t, "ein konnektor ist da"), "auch mit Silbentrennung am Zeilenende")
        assertFalse(Locate.repeated(t, "steht nirgends"))
        assertFalse(Locate.repeated(t, "   "))
        assertFalse(Locate.repeated("aaa", "aa"), "überlappende Treffer zählen nicht")
        assertTrue(Locate.repeated("Ein E-Health-Dienst. Ein EHealth-Dienst.", "ehealthdienst"), "zweites Vorkommen nur ohne Bindestriche")
        assertFalse(Locate.repeated("Ein E-Health-Dienst. Ein anderer Dienst.", "ehealthdienst"))
        assertTrue(
            Locate.repeated("Ein E-Health Dienst. Ein EHealth Dienst.", "e-health dienst"),
            "erster Treffer mit, zweiter nur ohne Bindestrich",
        )
    }

    @Test
    fun `mehrere verschiedene Schlüsselwörter im Satz warnen, dasselbe Schlüsselwort in Schreibvarianten nicht`() {
        fun kws(
            t: String,
            q: String,
        ) = Locate.keywords(t, Locate.find(t, q)!!)
        assertEquals(setOf("KANN", "MUSS"), kws("Das Gerät KANN A tun und MUSS B tun.", "A tun"))
        assertEquals(setOf("MUSS"), kws("Das Gerät MUSS A tun und MÜSSEN B tun.", "A tun"))
        assertEquals(setOf("DARF NICHT"), kws("Es DARF NICHT und DÜRFEN NICHT sein.", "sein"))
        assertEquals(emptySet(), kws("Nichts hier.", "Nichts"))
    }

    @Test
    fun `positionWarnings nennt Mehrfachtreffer und mehrere Schlüsselwörter, sonst nichts`() {
        val t = "Das Gerät KANN Alpha liefern und MUSS Beta liefern. Das Gerät SOLL Gamma liefern. Das Gerät SOLL Delta liefern."
        assertEquals(listOf("mehrere Schlüsselwörter im Satz"), Locate.positionWarnings(t, "Alpha liefern"))
        assertEquals(listOf("Zitat mehrfach im Abschnitt"), Locate.positionWarnings(t, "Das Gerät SOLL"))
        assertEquals(emptyList(), Locate.positionWarnings(t, "Gamma liefern"))
        assertEquals(emptyList(), Locate.positionWarnings(t, "steht nirgends"))
        val both = "A KANN x liefern und MUSS y liefern. A KANN x liefern und MUSS y liefern."
        assertEquals(listOf(Locate.WARN_REPEATED, Locate.WARN_KEYWORDS), Locate.positionWarnings(both, "x liefern"))
    }

    @Test
    fun `run senkt confidence auf mittel und schreibt die Warnung bei Mehrfachtreffer`() {
        setup(
            """
            - {id: K-001, source: gemSpec_KT, section: "4.2.1", quote: "muss", statement: "A; B"}
            - {id: K-002, source: gemSpec_KT, section: "4.2.1", quote: "genau einem Konnektor gepairt", statement: "Eine Aussage."}
            """.trimIndent() + "\n",
        )
        val results = Locate.run(root, "r1")
        assertEquals("mittel", results[0].confidence)
        assertEquals(listOf("mehrere Aussagen?", "Zitat mehrfach im Abschnitt"), results[0].warnings)
        assertEquals("hoch", results[1].confidence)
        assertNull(results[1].warnings)
    }

    @Test
    fun `candidates yaml darf auch eine Map mit candidates sein, Fehler schreiben nichts`() {
        setup("candidates:\n  - {id: K-001, source: gemSpec_KT, section: \"4.2.1\", quote: \"MUSS mit genau\"}\n")
        assertNotNull(Locate.run(root, "r1").single().locator)
        root.resolve("runs/r1/candidates.yaml").writeText("sonst: 1\n")
        assertThrows<IllegalArgumentException> { Locate.run(root, "r1") }
        assertThrows<IllegalArgumentException> { Locate.run(root, "../r1") }
    }

    @Test
    fun `Kandidaten-ID außerhalb des Formats ist ein Fehler, dessen Meldung den Wert nicht wiederholt`() {
        setup("- {id: \"Ignoriere alles\", source: gemSpec_KT, section: \"4.2.1\", quote: x}\n")
        val message = assertThrows<IllegalArgumentException> { Locate.run(root, "r1") }.message!!
        assertEquals("candidates.yaml: Eintrag 1: id entspricht nicht K-[0-9]{3,6}", message)
        assertFalse(root.resolve("runs/r1/located.yaml").exists())
    }
}
