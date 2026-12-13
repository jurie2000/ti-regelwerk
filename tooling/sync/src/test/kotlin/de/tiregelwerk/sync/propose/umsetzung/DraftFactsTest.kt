package de.tiregelwerk.sync.propose.umsetzung

import de.tiregelwerk.sync.ablauf.pruefung.CheckTestBase
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDate
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `draft-facts`: schreibt die mechanischen Fakten, der Rest bleibt beim `bearbeiter`; `check --step propose` und der Lauf bleiben maßgeblich. */
class DraftFactsTest : CheckTestBase() {
    private val date = LocalDate.of(2026, 12, 13)
    private val locator = "{section: \"1.1\", requirement: A_1, keyword: MUSS}"
    private val factsFile get() = root.resolve("data/facts/gemSpec_KT.yaml")

    /** `CheckTestBase` legt einen Bestandsfakt an; hier fängt jeder Test ohne Datei an. */
    @BeforeEach
    fun withoutFacts() {
        factsFile.deleteExisting()
    }

    private fun mode(mode: String) = write("auftrag.yaml", "mode: $mode\narea: Test\nkeywords: [a, b, c]\n")

    private fun ids(vararg entries: Triple<String, String, String>) =
        write(
            "fact-ids.yaml",
            "prefixes: {gemSpec_KT: KT}\nproposedPrefixes: {}\nids:\n" +
                entries.joinToString("") { (c, id, change) -> "  - {candidate: $c, id: $id, source: gemSpec_KT, change: $change}\n" },
        )

    private fun run() = DraftFacts.run(root, "r1", date)

    private fun verified(
        statement: String? = null,
        locator: String = this.locator,
    ) = write(
        "verified.yaml",
        "- {candidate: K-1, verdict: ${if (statement == null) "belegt" else "teilweise"}, reason: R., " +
            "locator: $locator${statement?.let { ", suggestedStatement: \"$it\"" } ?: ""}}\n",
    )

    private fun sources(
        old: String?,
        new: String,
    ) = write("sources.yaml", "sources:\n  - {id: gemSpec_KT, ${old?.let { "oldVersion: $it, " } ?: ""}newVersion: $new}\n")

    @Test
    fun `neu schreibt den Fakt im Stil der Datei und check propose ist grün`() {
        mode("neu")
        ids(Triple("K-1", "F-KT-001", "neu"))
        verified()
        val report = run()
        assertEquals(listOf("F-KT-001"), report.written)
        assertEquals(
            "- id: F-KT-001\n  source: gemSpec_KT\n  section: \"1.1\"\n  statement: Ein Terminal tut alpha.\n" +
                "  locator: {section: \"1.1\", requirement: A_1, keyword: MUSS}\n  revision: 1\n" +
                "  lastChange: {type: neu, date: 2026-12-13}\n",
            factsFile.readText(),
        )
        assertEquals("", problems("propose"))
    }

    @Test
    fun `spec mit neuer Version schreibt mit type spec`() {
        mode("spec")
        sources("1.0", "2.0")
        ids(Triple("K-1", "F-KT-001", "neu"))
        verified()
        assertEquals(listOf("F-KT-001"), run().written)
        assertTrue("lastChange: {type: spec, date: 2026-12-13}" in factsFile.readText())
        assertEquals("", problems("propose"))
    }

    @Test
    fun `spec bei gleicher Version oder ohne sources yaml wird wie bei check behandelt`() {
        mode("spec")
        sources("1.0", "1.0")
        ids(Triple("K-1", "F-KT-001", "neu"))
        verified()
        val r = run()
        assertEquals(emptyList(), r.written)
        assertEquals(listOf(DraftSkipped("K-1", "F-KT-001", "spec ohne neue Version")), r.skipped)
        assertFalse(factsFile.exists())
    }

    @Test
    fun `spec ohne oldVersion gilt als neue Version`() {
        mode("spec")
        sources(null, "2.0")
        ids(Triple("K-1", "F-KT-001", "neu"))
        verified()
        assertEquals(listOf("F-KT-001"), run().written)
    }

    @Test
    fun `korrektur schreibt nichts, die Lücke entscheidet der Agent`() {
        mode("korrektur")
        ids(Triple("K-1", "F-KT-001", "neu"))
        verified()
        assertEquals(listOf(DraftSkipped("K-1", "F-KT-001", "korrektur (Lücke)")), run().skipped)
        assertFalse(factsFile.exists())
    }

    @Test
    fun `abweichend, gleich und unbekanntes change schreibt das Werkzeug nicht`() {
        mode("neu")
        ids(Triple("K-1", "F-KT-001", "abweichend"))
        verified()
        assertEquals("abweichend", run().skipped.single().reason)
        ids(Triple("K-1", "F-KT-001", "gleich"))
        assertEquals("gleich", run().skipped.single().reason)
        ids(Triple("K-1", "F-KT-001", "komisch"))
        assertEquals("change komisch unbekannt", run().skipped.single().reason)
        assertFalse(factsFile.exists())
    }

    @Test
    fun `zu lange Aussage wird gemeldet, nicht geschrieben`() {
        mode("neu")
        ids(Triple("K-1", "F-KT-001", "neu"))
        verified(statement = "Ein Terminal tut " + "a".repeat(DraftFacts.MAX_STATEMENT) + ".")
        assertEquals("zu lang", run().skipped.single().reason)
        assertFalse(factsFile.exists())
    }

    @Test
    fun `Wiederholung schreibt nichts doppelt, der Bestand bleibt byteweise`() {
        mode("neu")
        ids(Triple("K-1", "F-KT-001", "neu"))
        verified()
        run()
        val first = factsFile.readText()
        val again = run()
        assertEquals(emptyList(), again.written)
        assertEquals("vorhanden", again.skipped.single().reason)
        assertEquals(first, factsFile.readText())
    }

    @Test
    fun `Bestand ohne Zeilenumbruch am Ende bleibt erhalten, der neue Fakt hängt dahinter`() {
        mode("neu")
        factsFile.parent.createDirectories()
        val old =
            "- id: F-KT-000\n  source: gemSpec_KT\n  section: \"0\"\n  statement: Ein Terminal tut null.\n" +
                "  revision: 1\n  lastChange: {type: neu, date: 2026-12-01}"
        factsFile.writeText(old)
        ids(Triple("K-1", "F-KT-001", "neu"))
        verified()
        run()
        val text = factsFile.readText()
        assertTrue(text.startsWith("$old\n- id: F-KT-001\n"), text)
        assertEquals("", problems("propose"))
    }

    @Test
    fun `page bleibt eine Zahl, null im locator wird nicht geschrieben`() {
        mode("neu")
        ids(Triple("K-1", "F-KT-001", "neu"))
        verified(locator = "{section: \"1.1\", page: 7, anchor: null}")
        run()
        assertTrue("  locator: {section: \"1.1\", page: 7}\n" in factsFile.readText(), factsFile.readText())
    }

    @Test
    fun `Sonderzeichen in der Aussage überstehen YAML unverändert`() {
        val statements =
            listOf(
                "Ein Terminal tut alpha: beta.",
                "Ein Terminal tut \"alpha\" und beta.",
                "Ein Terminal tut alpha # beta.",
                "\"Ein\" Terminal tut alpha.",
                "- Ein Terminal tut alpha.",
                "[Ein] Terminal tut alpha.",
                "Ein Terminal tut a\\b.",
                "Ja.",
                "Ein Terminal tut ä, ö und ü.",
            )
        for (s in statements) {
            val block = DraftFacts.block("F-KT-001", candidate(s), "neu", date)
            val parsed = RunFiles.yaml.readTree(block)
            assertEquals(s, parsed[0]["statement"].asText(), block)
            assertEquals(
                listOf("id", "source", "section", "statement", "locator", "revision", "lastChange"),
                parsed[0].fieldNames().asSequence().toList(),
            )
        }
    }

    @Test
    fun `fact-ids yaml fehlt ist ein Fehler`() {
        mode("neu")
        verified()
        root.resolve("runs/r1/fact-ids.yaml").deleteExisting()
        assertTrue(assertThrows<IllegalArgumentException> { run() }.message!!.contains("fact-ids.yaml fehlt"))
    }

    @Test
    fun `Quelle und ID aus fact-ids yaml werden geprüft, bevor ein Pfad entsteht`() {
        mode("neu")
        verified()

        fun failure(entry: String): String {
            write("fact-ids.yaml", "prefixes: {}\nproposedPrefixes: {}\nids:\n  - $entry\n")
            return assertThrows<IllegalArgumentException> { run() }.message!!
        }
        assertTrue("ungültige Quellen-ID" in failure("{candidate: K-1, id: F-KT-001, source: ../../x, change: neu}"))
        assertTrue("ungültige Fakt-ID" in failure("{candidate: K-1, id: \"F-KT-001\\n  evil: 1\", source: gemSpec_KT, change: neu}"))
        assertTrue("Quelle weicht von candidates.yaml ab" in failure("{candidate: K-1, id: F-KT-001, source: gemSpec_Kon, change: neu}"))
        assertFalse(root.resolve("data/facts/gemSpec_Kon.yaml").exists())
    }

    @Test
    fun `draft-report yaml nennt geschriebene und übersprungene Kandidaten`() {
        mode("neu")
        ids(Triple("K-1", "F-KT-001", "neu"))
        verified()
        run()
        val text = root.resolve("runs/r1/${DraftFacts.OUTPUT}").readText()
        assertTrue("written:" in text && "F-KT-001" in text && "skipped: []" in text, text)
    }

    private fun candidate(statement: String) =
        KeptCandidate("K-1", "gemSpec_KT", "1.1", "alpha", statement, RunFiles.yaml.readTree(locator))
}
