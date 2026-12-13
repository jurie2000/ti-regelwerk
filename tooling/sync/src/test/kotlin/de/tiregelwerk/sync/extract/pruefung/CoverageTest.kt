package de.tiregelwerk.sync.extract.pruefung

import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.run
import de.tiregelwerk.sync.sections.umsetzung.Anforderungsfilter
import de.tiregelwerk.sync.sections.umsetzung.Requirement
import de.tiregelwerk.sync.sections.umsetzung.Requirements
import de.tiregelwerk.sync.sections.umsetzung.Sectioner
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** P-012: requirements.yaml aus HTML und PDF, Werkzeug `coverage` mit allen Fehlerfällen. */
class CoverageTest {
    @TempDir
    lateinit var root: Path

    private val html =
        """<html><body><main>
        <h2 id="2">2 Architektur</h2>
        <h3 id="2.1">2.1 Pairing</h3>
        <p>TIP1-A_3067 - Pairing begrenzen</p><p>Ein Gerät MUSS höchstens einmal gepairt sein.</p>
        <p>Siehe A_17225-01 - ein Verweis im Fließtext zählt nicht.</p>
        <p>[=>] A_17225-01 - Sicherer Kanal</p><p>Der Kanal SOLL verschlüsselt sein.</p>
        <p>GS-A_4357 – Algorithmen</p><p>Text mit Gedankenstrich in der Kopfzeile.</p>
        <h3 id="2.2">2.2 Ohne Anforderung</h3><p>Nur Text mit A_1 im Satz.</p>
        <h2 id="3">3 Betrieb</h2><p>A_55 - Betrieb melden</p><p>Zeile.</p>
        </main></body></html>"""

    @Test
    fun `HTML liefert Anforderungen in Dokumentreihenfolge mit Abschnitt und Titel, Verweise zählen nicht`() {
        val sections = Sectioner.fromHtml(html)
        val found = sections.flatMap { Requirements.of(it) }
        assertEquals(
            listOf(
                Requirement("TIP1-A_3067", "2.1", "Pairing begrenzen"),
                Requirement("A_17225-01", "2.1", "Sicherer Kanal"),
                Requirement("GS-A_4357", "2.1", "Algorithmen"),
                Requirement("A_55", "3", "Betrieb melden"),
            ),
            found,
        )
        assertEquals(0, Requirements.of(sections.first { it.number == "2.2" }).size)
    }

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
    fun `PDF liefert Anforderungen mit Abschnittsnummer über Seiten hinweg, Verweise zählen nicht`() {
        val bytes =
            pdfOf(
                listOf(
                    listOf("1 Einordnung", "A_100 - Erste Anforderung", "Der Dienst MUSS laufen.", "Siehe A_101 und A_102 im Text."),
                    listOf("TIP1-A_3067 - Zweite auf Seite zwei", "Text.", "2 Betrieb", "[=>] GS-A_4357 - Dritte", "Text."),
                ),
            )
        val found = Sectioner.fromPdf(bytes).flatMap { Requirements.of(it) }
        assertEquals(
            listOf(
                Requirement("A_100", "1", "Erste Anforderung"),
                Requirement("TIP1-A_3067", "1", "Zweite auf Seite zwei"),
                Requirement("GS-A_4357", "2", "Dritte"),
            ),
            found,
        )
    }

    // --- coverage ---

    private val runDir get() = root.resolve("runs/r1")

    private fun write(
        rel: String,
        text: String,
    ) = runDir.resolve(rel).also { it.parent.createDirectories() }.writeText(text.trimIndent() + "\n")

    /** Quelle gemSpec_KT: 2.1 (A_1, A_2, A_3), 2.2 (A_4), 3 (A_5, A_6). Kandidaten K-001 zu A_1 und K-002 zu A_2. */
    private fun fixture(coverage: String) {
        write(
            "sources.yaml",
            """
            sources:
              - {id: gemSpec_KT, url: "https://gemspec.gematik.de/x/", resolvedUrl: "https://gemspec.gematik.de/x/", newVersion: "1.0", retrieved: "2026-12-07", status: neu}
            """,
        )
        write(
            "text/gemSpec_KT/toc.yaml",
            """
            source: gemSpec_KT
            sections:
              - {number: "2.1", title: Pairing, chars: 10, file: "2.1.txt", requirements: 3}
              - {number: "2.2", title: Kanal, chars: 10, file: "2.2.txt", requirements: 1}
              - {number: "3", title: Betrieb, chars: 10, file: "3.txt", requirements: 2}
            """,
        )
        write(
            "text/gemSpec_KT/requirements.yaml",
            """
            source: gemSpec_KT
            requirements:
              - {id: A_1, section: "2.1", title: Eins}
              - {id: A_2, section: "2.1", title: Zwei}
              - {id: A_3, section: "2.1", title: Drei}
              - {id: A_4, section: "2.2", title: Vier}
              - {id: A_5, section: "3", title: Fünf}
              - {id: A_6, section: "3", title: Sechs}
            """,
        )
        write("text/gemSpec_KT/2.1.txt", "A_1 - Eins\nEin Gerät MUSS A tun.\nA_2 - Zwei\nEin Gerät SOLL B tun.\nA_3 - Drei\nTabelle.")
        write("text/gemSpec_KT/2.2.txt", "A_4 - Vier\nText vier.")
        write("text/gemSpec_KT/3.txt", "A_5 - Fünf\nText fünf.\nA_6 - Sechs\nText sechs.")
        write(
            "candidates.yaml",
            """
            - {id: K-001, source: gemSpec_KT, section: "2.1", quote: "MUSS A tun", statement: x, confidence: hoch, note: null}
            - {id: K-002, source: gemSpec_KT, section: "2.1", quote: "SOLL B tun", statement: y, confidence: hoch, note: null}
            """,
        )
        write("coverage.yaml", coverage)
    }

    private val read21 =
        """
        read:
          - {source: gemSpec_KT, section: "2.1"}
        rejected:
          - {id: A_3, reason: "Tabelle, keine einzelne Aussage"}
        """

    @Test
    fun `alles aufgenommen oder verworfen, nicht gelesene Abschnitte werden gezählt und das Ergebnis geschrieben`() {
        fixture(read21)
        val r = Coverage.run(root, "r1")
        assertEquals(emptyList(), r.violations)
        val s = r.sources.single()
        assertEquals(
            SourceCoverage(
                "gemSpec_KT",
                1,
                3,
                2,
                listOf(RejectedRequirement("A_3", "Tabelle, keine einzelne Aussage")),
                emptyList(),
                listOf(UnreadSection("2.2", 1), UnreadSection("3", 2)),
                TextCoverage(0, 0, emptyList(), emptyList()),
            ),
            s,
        )
        assertEquals("gemSpec_KT: 3 Anforderungen, 2 aufgenommen, 1 verworfen, 0 offen, 2 Abschnitte nicht gelesen", s.line())
        val text = runDir.resolve("coverage-result.yaml").readText()
        assertTrue(text.contains("A_3") && text.contains("section: \"2.2\"") && text.contains("violations: []"), text)
    }

    /** Fixture mit Fassung A_1-02 (und optional A_1-03 im ungelesenen Abschnitt 3); K-001 trägt [note]. */
    private fun withVariant(
        note: String,
        third: Boolean = false,
    ) {
        fixture(
            """
            read:
              - {source: gemSpec_KT, section: "2.1"}
            rejected:
              - {id: A_3, reason: Tabelle}
              - {id: A_1-02, reason: "andere Fassung, nur als note"}
            """,
        )
        val req = runDir.resolve("text/gemSpec_KT/requirements.yaml")
        val extra = if (third) "  - {id: A_1-03, section: \"3\", title: Dritte}\n" else ""
        req.writeText(req.readText() + "  - {id: A_1-02, section: \"2.1\", title: Fassung}\n" + extra)
        val cand = runDir.resolve("candidates.yaml")
        cand.writeText(cand.readText().replaceFirst("note: null", "note: $note"))
    }

    private fun violations() = Coverage.run(root, "r1").violations

    @Test
    fun `Fassung ohne note ist ein Verstoß mit genauer Meldung`() {
        withVariant("null")
        assertEquals(listOf("Kandidat K-001: A_1 hat weitere Fassungen, die note nennt A_1-02 nicht"), violations())
    }

    @Test
    fun `leere note zählt wie keine`() {
        withVariant("\"  \"")
        assertEquals(1, violations().size)
    }

    @Test
    fun `note mit der ID der Fassung genügt`() {
        withVariant("\"Gilt laut A_1-02 erst ab V2.\"")
        assertEquals(emptyList(), violations())
    }

    @Test
    fun `note mit längerer ID nennt die Fassung nicht`() {
        withVariant("\"siehe A_1-020\"")
        assertEquals(1, violations().size)
    }

    @Test
    fun `fehlende Fassung aus ungelesenem Abschnitt wird gemeldet, genannte nicht`() {
        withVariant("\"Weitere Fassung: A_1-02\"", third = true)
        assertEquals(listOf("Kandidat K-001: A_1 hat weitere Fassungen, die note nennt A_1-03 nicht"), violations())
    }

    @Test
    fun `variants kennt nur gleiche Basis, nicht Präfix oder andere Nummer`() {
        val ids = listOf("TIP1-A_4538", "TIP1-A_4538-02", "TIP1-A_45", "A_4538", "TIP1-A_4538-03")
        assertEquals(listOf("TIP1-A_4538", "TIP1-A_4538-03"), Requirements.variants(ids, "TIP1-A_4538-02"))
        assertEquals(emptyList(), Requirements.variants(ids, "TIP1-A_45"))
        assertEquals(emptyList(), Requirements.variants(listOf("A_1-02"), "A_1-02"))
        assertEquals(emptyList(), Requirements.variants(listOf("AF-1", "AF-2"), "AF-1"))
    }

    @Test
    fun `mentions nimmt nur ganze IDs`() {
        assertTrue(Requirements.mentions("Weitere Fassung: A_1-02.", "A_1-02"))
        assertTrue(Requirements.mentions("siehe A_1, A_1-02", "A_1"))
        assertTrue(!Requirements.mentions("siehe A_1-02", "A_1"))
        assertTrue(!Requirements.mentions("siehe A_1-020", "A_1-02"))
        assertTrue(!Requirements.mentions("siehe XA_1", "A_1"))
    }

    @Test
    fun `offene Anforderung ist ein Verstoß`() {
        fixture(
            """
            read:
              - {source: gemSpec_KT, section: "2.1"}
              - {source: gemSpec_KT, section: "2.2"}
            rejected:
              - {id: A_3, reason: Tabelle}
            """,
        )
        val r = Coverage.run(root, "r1")
        assertEquals(listOf("A_4"), r.sources.single().open)
        assertTrue(r.violations.single().contains("1 Anforderungen offen (A_4)"), r.violations.toString())
    }

    @Test
    fun `Verwurf ohne Grund ist ein Verstoß, leerer Grund auch`() {
        fixture("read:\n  - {source: gemSpec_KT, section: \"2.1\"}\nrejected:\n  - {id: A_3}")
        assertTrue(
            Coverage
                .run(root, "r1")
                .violations
                .single()
                .contains("A_3 ohne Grund"),
        )
        write("coverage.yaml", "read:\n  - {source: gemSpec_KT, section: \"2.1\"}\nrejected:\n  - {id: A_3, reason: \"  \"}")
        assertTrue(
            Coverage
                .run(root, "r1")
                .violations
                .single()
                .contains("A_3 ohne Grund"),
        )
    }

    @Test
    fun `unbekannte ID in rejected und ID aus nicht gelesenem Abschnitt sind Verstöße`() {
        fixture(read21.trimIndent() + "\n  - {id: A_999, reason: x}\n  - {id: A_5, reason: x}")
        val v = Coverage.run(root, "r1").violations
        assertEquals(2, v.size, v.toString())
        assertTrue(v.any { it.contains("A_999") && it.contains("keine Anforderung eines gelesenen Abschnitts") })
        assertTrue(v.any { it.contains("A_5") })
    }

    @Test
    fun `unbekannter Abschnitt und unbekannte Quelle in read sind Verstöße`() {
        fixture(
            "read:\n  - {source: gemSpec_KT, section: \"2.1\"}\n  - {source: gemSpec_KT, section: \"9.9\"}\n" +
                "  - {source: gemSpec_X, section: \"1\"}\nrejected:\n  - {id: A_3, reason: x}",
        )
        val v = Coverage.run(root, "r1").violations
        assertEquals(2, v.size, v.toString())
        assertTrue(v.any { it.contains("Abschnitt 9.9 nicht im Inhaltsverzeichnis von gemSpec_KT") })
        assertTrue(v.any { it.contains("unbekannte Quelle gemSpec_X") })
    }

    /** Issue #41: Das LLM liefert read und rejected in wechselnder Reihenfolge; Ergebnis und Datei bleiben gleich. */
    @Test
    fun `Reihenfolge in coverage yaml ändert Ergebnis und Verstöße nicht`() {
        val read =
            listOf(
                "{source: gemSpec_KT, section: \"2.1\"}",
                "{source: gemSpec_KT, section: \"9.9\"}",
                "{source: gemSpec_X, section: \"1\"}",
            )
        val rejected = listOf("{id: A_999, reason: x}", "{id: A_3, reason: Tabelle}", "{id: A_3, reason: Liste}", "{id: A_5, reason: y}")

        fun result(order: (List<String>) -> List<String>): Pair<CoverageResult, String> {
            write(
                "coverage.yaml",
                "read:\n" + order(read).joinToString("") { "  - $it\n" } + "rejected:\n" + order(rejected).joinToString("") { "  - $it\n" },
            )
            return Coverage.run(root, "r1") to runDir.resolve("coverage-result.yaml").readText()
        }
        fixture(read21)
        val first = result { it }
        assertEquals(first, result { it.reversed() })
        assertEquals(
            "Liste",
            first.first.sources
                .single()
                .rejected
                .single()
                .reason,
            "bei doppeltem Verwurf zählt ein fester Grund",
        )
    }

    @Test
    fun `doppelter Verwurf ohne und mit Grund meldet den Verstoß und behält den vorhandenen Grund`() {
        fixture("read:\n  - {source: gemSpec_KT, section: \"2.1\"}\nrejected:\n  - {id: A_3}\n  - {id: A_3, reason: Tabelle}")
        val r = Coverage.run(root, "r1")
        assertEquals(listOf("rejected: A_3 ohne Grund"), r.violations)
        assertEquals(
            "Tabelle",
            r.sources
                .single()
                .rejected
                .single()
                .reason,
        )
    }

    @Test
    fun `Quelle ohne requirements yaml ist ein Verstoß`() {
        fixture(read21)
        runDir.resolve("text/gemSpec_KT/requirements.yaml").deleteExisting()
        val r = Coverage.run(root, "r1")
        assertTrue(r.violations.any { it.contains("gemSpec_KT: requirements.yaml fehlt") }, r.violations.toString())
        assertTrue(r.sources.isEmpty())
    }

    @Test
    fun `fehlende coverage yaml wird abgelehnt`() {
        fixture(read21)
        runDir.resolve("coverage.yaml").deleteExisting()
        assertThrows<java.nio.file.NoSuchFileException> { Coverage.run(root, "r1") }
    }

    // --- Text ohne Anforderung ---

    @Test
    fun `freeWords zählt Text vor der ersten Kopfzeile und nach der Endmarke, nicht im Block`() {
        assertEquals(0, Requirements.freeWords("A_1 - Eins\nDas Gerät MUSS A tun.\n[<=]"))
        assertEquals(3, Requirements.freeWords("Einleitung mit Text\nA_1 - Eins\nDas Gerät MUSS A tun.\n[<=]"))
        assertEquals(2, Requirements.freeWords("A_1 - Eins\nDas Gerät MUSS A tun.\n[<=]\nNachtrag hier.\nA_2 - Zwei\nText."))
        assertEquals(0, Requirements.freeWords("A_1 - Eins\nOhne Endmarke bis zur nächsten Kopfzeile.\nA_2 - Zwei\nText bis zum Ende."))
        assertEquals(4, Requirements.freeWords("Nur Fließtext ohne Anforderung."))
        assertEquals(0, Requirements.freeWords("A_1 - Eins\nA_2 - Zwei\nText im Block."), "Kopfzeilen direkt hintereinander")
        assertEquals(
            0,
            Requirements.freeWords("A_1 - Eins\nText eins.\nA_2 - Zwei\nText zwei.\n[<=]"),
            "Endmarke hinter der nächsten Kopfzeile schließt nur den zweiten Block",
        )
    }

    @Test
    fun `Text ohne Anforderung zählt ab genau 10 Wörtern`() {
        textFixture(readAll)
        write("text/gemSpec_KT/2.1.txt", "A_1 - Eins\nEin Gerät MUSS A tun.\nA_2 - Zwei\nEin Gerät SOLL B tun.\nA_3 - Drei\nTabelle.")
        write("text/gemSpec_KT/3.txt", "eins zwei drei vier fünf sechs sieben acht neun")
        assertEquals(
            0,
            Coverage
                .run(root, "r1")
                .sources
                .single()
                .text.sections,
        )
        write("text/gemSpec_KT/3.txt", "eins zwei drei vier fünf sechs sieben acht neun zehn")
        assertEquals(
            TextCoverage(1, 0, emptyList(), listOf("3")),
            Coverage
                .run(root, "r1")
                .sources
                .single()
                .text,
        )
    }

    private val prose = "Das Kartenterminal verbindet sich nach dem Start immer zuerst mit dem lokalen Netz der Praxis."

    /** 2.1 bekommt Text nach der Endmarke von A_3; 2.2 ist ein Abschnitt nur mit Fließtext. */
    private fun textFixture(coverage: String) {
        fixture(coverage)
        write(
            "text/gemSpec_KT/2.1.txt",
            "A_1 - Eins\nEin Gerät MUSS A tun.\nA_2 - Zwei\nEin Gerät SOLL B tun.\nA_3 - Drei\nTabelle.\n[<=]\n$prose",
        )
        write("text/gemSpec_KT/2.2.txt", "Kurz.")
        write("text/gemSpec_KT/3.txt", prose)
        write(
            "text/gemSpec_KT/toc.yaml",
            """
            source: gemSpec_KT
            sections:
              - {number: "2.1", title: Pairing, chars: 10, file: "2.1.txt", requirements: 3}
              - {number: "2.2", title: Kanal, chars: 10, file: "2.2.txt"}
              - {number: "3", title: Betrieb, chars: 10, file: "3.txt"}
            """,
        )
        write(
            "text/gemSpec_KT/requirements.yaml",
            "source: gemSpec_KT\nrequirements:\n  - {id: A_1, section: \"2.1\", title: Eins}\n" +
                "  - {id: A_2, section: \"2.1\", title: Zwei}\n  - {id: A_3, section: \"2.1\", title: Drei}",
        )
    }

    private val readAll =
        """
        read:
          - {source: gemSpec_KT, section: "2.1"}
          - {source: gemSpec_KT, section: "2.2"}
          - {source: gemSpec_KT, section: "3"}
        rejected:
          - {id: A_3, reason: Tabelle}
        """

    @Test
    fun `Text ohne Anforderung ohne Kandidat und ohne Verwurf ist offen, kurzer Rest zählt nicht`() {
        textFixture(readAll)
        val r = Coverage.run(root, "r1")
        assertEquals(TextCoverage(2, 0, emptyList(), listOf("2.1", "3")), r.sources.single().text)
        assertEquals(listOf("Quelle gemSpec_KT: 2 Abschnitte mit Text ohne Anforderung offen (2.1, 3)"), r.violations)
        assertTrue(
            r.sources
                .single()
                .line()
                .endsWith("; Text ohne Anforderung in 2 Abschnitten: 0 aufgenommen, 0 verworfen, 2 offen"),
        )
    }

    @Test
    fun `Kandidat im Text nach der Endmarke deckt den Text ab, nicht die Anforderung davor`() {
        textFixture(
            """
            read:
              - {source: gemSpec_KT, section: "2.1"}
              - {source: gemSpec_KT, section: "3"}
            rejectedText:
              - {source: gemSpec_KT, section: "3", reason: Einleitung}
            """,
        )
        write(
            "candidates.yaml",
            """
            - {id: K-001, source: gemSpec_KT, section: "2.1", quote: "MUSS A tun", statement: x}
            - {id: K-002, source: gemSpec_KT, section: "2.1", quote: "SOLL B tun", statement: y}
            - {id: K-003, source: gemSpec_KT, section: "2.1", quote: "zuerst mit dem lokalen Netz", statement: z}
            """,
        )
        val r = Coverage.run(root, "r1")
        val s = r.sources.single()
        assertEquals(TextCoverage(2, 1, listOf(RejectedText("3", "Einleitung")), emptyList()), s.text)
        assertEquals(listOf("A_3"), s.open, "Text nach [<=] zählt nicht für A_3")
        assertEquals(listOf("Quelle gemSpec_KT: 1 Anforderungen offen (A_3)"), r.violations)
    }

    @Test
    fun `Kandidat mit Verweis auf eine fremde ID deckt Fließtext ab`() {
        textFixture(readAll)
        write("text/gemSpec_KT/3.txt", "Das Kartenterminal folgt A_77 und verbindet sich nach dem Start immer zuerst mit dem Netz.")
        write(
            "candidates.yaml",
            """
            - {id: K-001, source: gemSpec_KT, section: "2.1", quote: "MUSS A tun", statement: x}
            - {id: K-002, source: gemSpec_KT, section: "2.1", quote: "SOLL B tun", statement: y}
            - {id: K-003, source: gemSpec_KT, section: "2.1", quote: "zuerst mit dem lokalen Netz", statement: z}
            - {id: K-004, source: gemSpec_KT, section: "3", quote: "verbindet sich nach dem Start", statement: w}
            """,
        )
        val r = Coverage.run(root, "r1")
        assertEquals(TextCoverage(2, 2, emptyList(), emptyList()), r.sources.single().text)
        assertEquals(emptyList(), r.violations)
    }

    @Test
    fun `Kandidaten in Anforderungsblöcken decken den Text ohne Anforderung nicht ab`() {
        textFixture(readAll)
        val r = Coverage.run(root, "r1")
        assertEquals(TextCoverage(2, 0, emptyList(), listOf("2.1", "3")), r.sources.single().text)
        assertEquals(emptyList(), r.sources.single().open)
    }

    @Test
    fun `Verwurf neben einem Kandidaten zählt nicht doppelt, Verwurf unter der Wortgrenze ist kein Verstoß`() {
        textFixture(
            readAll.trimIndent() +
                "\nrejectedText:\n  - {source: gemSpec_KT, section: \"2.1\", reason: x}\n  - {source: gemSpec_KT, section: \"2.2\", reason: y}",
        )
        write(
            "candidates.yaml",
            """
            - {id: K-001, source: gemSpec_KT, section: "2.1", quote: "MUSS A tun", statement: x}
            - {id: K-002, source: gemSpec_KT, section: "2.1", quote: "SOLL B tun", statement: y}
            - {id: K-003, source: gemSpec_KT, section: "2.1", quote: "zuerst mit dem lokalen Netz", statement: z}
            """,
        )
        val r = Coverage.run(root, "r1")
        assertEquals(TextCoverage(2, 1, emptyList(), listOf("3")), r.sources.single().text)
        assertEquals(listOf("Quelle gemSpec_KT: 1 Abschnitte mit Text ohne Anforderung offen (3)"), r.violations)
    }

    @Test
    fun `Kandidat einer anderen Quelle deckt nichts ab, mehrere Dateien je Abschnitt zählen zusammen`() {
        textFixture(readAll)
        write("text/gemSpec_KT/3.txt", "eins zwei drei vier fünf sechs")
        write("text/gemSpec_KT/3-2.txt", "sieben acht neun zehn elf zwölf")
        write(
            "text/gemSpec_KT/toc.yaml",
            """
            source: gemSpec_KT
            sections:
              - {number: "2.1", title: Pairing, chars: 10, file: "2.1.txt", requirements: 3}
              - {number: "2.2", title: Kanal, chars: 10, file: "2.2.txt"}
              - {number: "3", title: Betrieb, chars: 10, file: "3.txt"}
              - {number: "3", title: Betrieb, chars: 10, file: "3-2.txt"}
            """,
        )
        write("text/gemSpec_B/toc.yaml", "source: gemSpec_B\nsections:\n  - {number: \"3\", title: B, chars: 10, file: \"3.txt\"}")
        write("text/gemSpec_B/requirements.yaml", "source: gemSpec_B\nrequirements: []")
        write("text/gemSpec_B/3.txt", prose)
        write(
            "sources.yaml",
            """
            sources:
              - {id: gemSpec_KT, url: "https://gemspec.gematik.de/x/", resolvedUrl: "https://gemspec.gematik.de/x/", newVersion: "1.0", retrieved: "2026-12-07", status: neu}
              - {id: gemSpec_B, url: "https://gemspec.gematik.de/b/", resolvedUrl: "https://gemspec.gematik.de/b/", newVersion: "1.0", retrieved: "2026-12-07", status: neu}
            """,
        )
        write(
            "candidates.yaml",
            """
            - {id: K-001, source: gemSpec_KT, section: "2.1", quote: "MUSS A tun", statement: x}
            - {id: K-002, source: gemSpec_KT, section: "2.1", quote: "SOLL B tun", statement: y}
            - {id: K-003, source: gemSpec_B, section: "3", quote: "zuerst mit dem lokalen Netz", statement: z}
            """,
        )
        write("coverage.yaml", readAll.trimIndent().replace("rejected:", "  - {source: gemSpec_B, section: \"3\"}\nrejected:"))
        val bySource = Coverage.run(root, "r1").sources.associateBy { it.source }
        assertEquals(TextCoverage(1, 1, emptyList(), emptyList()), bySource.getValue("gemSpec_B").text)
        assertEquals(
            listOf("2.1", "3"),
            bySource.getValue("gemSpec_KT").text.open,
            "12 Wörter aus zwei Dateien, K-003 zählt nur für gemSpec_B",
        )
    }

    @Test
    fun `doppelter Verwurf von Text ohne und mit Grund meldet den Verstoß und behält den Grund`() {
        textFixture(
            readAll.trimIndent() +
                "\nrejectedText:\n  - {source: gemSpec_KT, section: \"3\"}\n  - {source: gemSpec_KT, section: \"3\", reason: x}" +
                "\n  - {source: gemSpec_KT, section: \"2.1\", reason: y}",
        )
        val r = Coverage.run(root, "r1")
        assertEquals(listOf("rejectedText: Abschnitt 3 von gemSpec_KT ohne Grund"), r.violations)
        assertEquals(
            listOf(RejectedText("2.1", "y"), RejectedText("3", "x")),
            r.sources
                .single()
                .text.rejected,
        )
    }

    @Test
    fun `rejectedText ohne Grund oder für einen nicht gelesenen Abschnitt ist ein Verstoß`() {
        textFixture(
            read21.trimIndent() +
                "\nrejectedText:\n  - {source: gemSpec_KT, section: \"2.1\"}\n  - {source: gemSpec_KT, section: \"3\", reason: x}",
        )
        val r = Coverage.run(root, "r1")
        assertEquals(
            listOf(
                "rejectedText: Abschnitt 2.1 von gemSpec_KT ohne Grund",
                "rejectedText: Abschnitt 3 von gemSpec_KT ist kein gelesener Abschnitt",
            ),
            r.violations,
        )
        assertEquals(
            listOf(RejectedText("2.1", "")),
            r.sources
                .single()
                .text.rejected,
        )
    }

    @Test
    fun `Befehl coverage druckt eine Zeile je Quelle, Exit 0 bei vollständiger Abdeckung und 1 bei Verstößen`() {
        fixture(read21)
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val args = listOf("coverage", "--run", "r1", "--root", root.toString())
        assertEquals(0, run(args, PrintStream(out), PrintStream(err)))
        assertEquals("gemSpec_KT: 3 Anforderungen, 2 aufgenommen, 1 verworfen, 0 offen, 2 Abschnitte nicht gelesen\n", out.toString())
        write("coverage.yaml", "read:\n  - {source: gemSpec_KT, section: \"2.1\"}\nrejected: []")
        assertEquals(1, run(args, PrintStream(ByteArrayOutputStream()), PrintStream(err)))
        assertTrue(err.toString().contains("A_3"), err.toString())
        assertTrue(runDir.resolve("coverage-result.yaml").exists())
    }

    @Test
    fun `Requirements blocks trennt Anforderungen an Endmarke und Kopfzeile, Freitext gehört zu keinem Block`() {
        val blocks = Requirements.blocks("Vorspann\nA_1 - Eins\nText eins MUSS.\n[<=]\nFreitext\nA_2 - Zwei\nText zwei SOLL.")
        assertEquals(listOf("A_1", "A_2"), blocks.keys.toList())
        assertTrue("MUSS" in blocks.getValue("A_1") && "Freitext" !in blocks.getValue("A_1"))
        assertTrue("SOLL" in blocks.getValue("A_2") && "Vorspann" !in blocks.getValue("A_2"))
    }

    @Test
    fun `Anforderungsfilter gilt nur in korrektur und nur mit Stichworten, Treffer ohne Rücksicht auf Groß- und Kleinschreibung`() {
        fun keywords(yaml: String) = Anforderungsfilter.keywords(RunFiles.yaml.readTree(yaml))
        assertEquals(listOf("pairing"), keywords("{mode: korrektur, keywords: [Pairing]}"))
        assertEquals(null, keywords("{mode: spec, keywords: [Pairing]}"))
        assertEquals(null, keywords("{mode: neu, keywords: [Pairing]}"))
        assertEquals(null, keywords("{mode: korrektur, keywords: []}"))
        assertEquals(null, keywords("{keywords: [Pairing]}"))
        assertEquals(listOf("A_1"), Anforderungsfilter.inScope("A_1 - Eins\nDas PAIRING gilt.\nA_2 - Zwei\nAnderes.", listOf("pairing")))
    }

    private val readOnly21 = "read:\n  - {source: gemSpec_KT, section: \"2.1\"}\n"

    @Test
    fun `korrektur zählt Anforderungen ohne Stichwort als außerhalb des Auftrags, nicht als offen, und nennt sie im Bericht`() {
        fixture(readOnly21)
        write("auftrag.yaml", "mode: korrektur\nids: [A_1]\nkeywords: [a tun, b tun]")
        val s =
            Coverage
                .run(root, "r1")
                .also { assertEquals(emptyList(), it.violations) }
                .sources
                .single()
        assertEquals(listOf("A_3"), s.outOfScope)
        assertEquals(emptyList(), s.open)
        assertTrue("1 außerhalb des Auftrags" in s.line(), s.line())
        val part = requireNotNull(CoverageReport.part(runDir))
        assertTrue("außerhalb des Auftrags (kein Stichwort im Text): A_3" in part.markdown, part.markdown)
        assertTrue(part.checks.any { "A_3" in it && "außerhalb des Auftrags" in it }, part.checks.toString())
    }

    @Test
    fun `eine Anforderung ohne Stichwort, die der extractor aufgenommen hat, zählt als aufgenommen, nicht als außerhalb`() {
        fixture(readOnly21)
        write("auftrag.yaml", "mode: korrektur\nids: [A_1]\nkeywords: [a tun]")
        val s = Coverage.run(root, "r1").sources.single()
        assertEquals(2, s.accepted)
        assertEquals(listOf("A_3"), s.outOfScope)
    }

    @Test
    fun `in spec und neu bleibt dieselbe Anforderung offen, der Filter gilt dort nicht`() {
        for (mode in listOf("spec", "neu")) {
            fixture(readOnly21)
            write("auftrag.yaml", "mode: $mode\nkeywords: [a tun]")
            val r = Coverage.run(root, "r1")
            assertEquals(listOf("A_3"), r.sources.single().open, mode)
            assertEquals(emptyList(), r.sources.single().outOfScope, mode)
            assertTrue(r.violations.any { "A_3" in it }, mode)
        }
    }

    @Test
    fun `ohne auftrag yaml gilt kein Filter`() {
        fixture(readOnly21)
        assertEquals(
            listOf("A_3"),
            Coverage
                .run(root, "r1")
                .sources
                .single()
                .open,
        )
    }

    @Test
    fun `Requirements blocks vereint doppelte IDs, endet ohne Marke an der nächsten Kopfzeile und liefert ohne Kopfzeile nichts`() {
        val twice = Requirements.blocks("A_1 - Eins\nerste Fassung.\nA_1 - Eins\nzweite Fassung mit Pairing.")
        assertEquals(listOf("A_1"), twice.keys.toList())
        assertTrue("erste" in twice.getValue("A_1") && "Pairing" in twice.getValue("A_1"))
        val unmarked = Requirements.blocks("A_1 - Eins\nohne Marke.\nA_2 - Zwei\nText zwei.\n[<=]")
        assertTrue("Text zwei" !in unmarked.getValue("A_1"), "A_1 endet an der Kopfzeile von A_2, die Marke dahinter gehört zu A_2")
        assertEquals(emptyMap(), Requirements.blocks(""))
        assertEquals(emptyMap(), Requirements.blocks("nur Freitext Pairing"))
    }

    @Test
    fun `Stichworte ohne Inhalt oder ohne Liste sind kein Filter, Sonderzeichen sind Text, nur der Block der Anforderung zählt`() {
        fun keywords(yaml: String) = Anforderungsfilter.keywords(RunFiles.yaml.readTree(yaml))
        assertEquals(null, keywords("{mode: korrektur, keywords: ['  ', '']}"))
        assertEquals(null, keywords("{mode: korrektur, keywords: Pairing}"))
        assertEquals(listOf("a.b"), keywords("{mode: korrektur, keywords: [' A.B ', '']}"))
        assertEquals(emptyList(), Anforderungsfilter.inScope("A_1 - x\nText axb.", listOf("a.b")))
        assertEquals(
            emptyList(),
            Anforderungsfilter.inScope("Pairing im Vorspann\nA_1 - x\nText.\n[<=]\nPairing im Freitext", listOf("pairing")),
        )
        val split = Anforderungsfilter.split("A_1 - x\nPairing.\nA_2 - y\nAnderes.", listOf("pairing"))
        assertEquals(listOf("A_1"), split.inScope)
        assertEquals(listOf("A_2"), split.outside)
    }

    private fun korrektur(keywords: String) = write("auftrag.yaml", "mode: korrektur\nids: [A_1]\nkeywords: [$keywords]")

    @Test
    fun `mehrere gelesene Abschnitte, offen und außerhalb nebeneinander, nur die Anforderung mit Stichwort bleibt ein Verstoß`() {
        fixture("read:\n  - {source: gemSpec_KT, section: \"2.1\"}\n  - {source: gemSpec_KT, section: \"3\"}\n")
        korrektur("text sechs")
        val r = Coverage.run(root, "r1")
        val s = r.sources.single()
        assertEquals(listOf("A_6"), s.open)
        assertEquals(listOf("A_3", "A_5"), s.outOfScope)
        assertEquals(1, r.violations.size, r.violations.toString())
        assertTrue("A_6" in r.violations.single() && "A_3" !in r.violations.single() && "A_5" !in r.violations.single())
    }

    @Test
    fun `eine verworfene Anforderung ohne Stichwort bleibt verworfen, ein nicht gelesener Abschnitt bleibt nicht gelesen`() {
        fixture(read21)
        korrektur("a tun")
        val s = Coverage.run(root, "r1").sources.single()
        assertEquals(emptyList(), s.outOfScope)
        assertEquals("A_3", s.rejected.single().id)
        assertEquals(listOf("2.2", "3"), s.unread.map { it.section })
    }

    @Test
    fun `eine ID aus requirements yaml ohne Block im Text bleibt offen, sie gilt nie als außerhalb des Auftrags`() {
        fixture(readOnly21)
        val req = runDir.resolve("text/gemSpec_KT/requirements.yaml")
        req.writeText(req.readText() + "  - {id: A_9, section: \"2.1\", title: Neun}\n")
        korrektur("a tun")
        val r = Coverage.run(root, "r1")
        assertEquals(listOf("A_9"), r.sources.single().open)
        assertEquals(listOf("A_3"), r.sources.single().outOfScope)
        assertTrue(r.violations.any { "A_9" in it }, r.violations.toString())
    }

    @Test
    fun `der Filter gilt je Quelle, die zweite Quelle hat eigene Abschnitte und eigene Stichwortbezüge`() {
        fixture("read:\n  - {source: gemSpec_KT, section: \"2.1\"}\n  - {source: gemSpec_X, section: \"1\"}\n")
        write(
            "text/gemSpec_X/toc.yaml",
            "source: gemSpec_X\nsections:\n  - {number: \"1\", title: X, chars: 10, file: \"1.txt\", requirements: 2}",
        )
        write(
            "text/gemSpec_X/requirements.yaml",
            "requirements:\n  - {id: A_7, section: \"1\", title: Sieben}\n  - {id: A_8, section: \"1\", title: Acht}",
        )
        write("text/gemSpec_X/1.txt", "A_7 - Sieben\nEin Gerät MUSS a tun.\nA_8 - Acht\nEin Gerät SOLL c tun.")
        korrektur("a tun")
        val sources = Coverage.run(root, "r1").sources.associateBy { it.source }
        assertEquals(listOf("A_3"), sources.getValue("gemSpec_KT").outOfScope)
        assertEquals(listOf("A_7"), sources.getValue("gemSpec_X").open)
        assertEquals(listOf("A_8"), sources.getValue("gemSpec_X").outOfScope)
    }

    @Test
    fun `im Modus spec steht keine Zeile zu außerhalb des Auftrags im Prüfbericht`() {
        fixture(read21)
        write("auftrag.yaml", "mode: spec\nkeywords: [a tun]")
        Coverage.run(root, "r1")
        val part = requireNotNull(CoverageReport.part(runDir))
        assertTrue("außerhalb des Auftrags" !in part.markdown, part.markdown)
        assertTrue(part.checks.none { "außerhalb des Auftrags" in it })
    }
}
