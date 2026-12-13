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
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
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
    private val konFile get() = root.resolve("data/facts/gemSpec_Kon.yaml")
    private val reportFile get() = root.resolve("runs/r1/${DraftFacts.OUTPUT}")

    /** `CheckTestBase` legt einen Bestandsfakt an; hier fängt jeder Test ohne Datei an. */
    @BeforeEach
    fun withoutFacts() {
        factsFile.deleteExisting()
    }

    private fun mode(mode: String) = write("auftrag.yaml", "mode: $mode\narea: Test\nkeywords: [a, b, c]\n")

    private fun entry(
        candidate: String,
        id: String,
        change: String = "neu",
        source: String = "gemSpec_KT",
    ) = "{candidate: $candidate, id: $id, source: $source, change: $change}"

    private fun ids(vararg entries: String) =
        write(
            "fact-ids.yaml",
            "prefixes: {gemSpec_KT: KT, gemSpec_Kon: KON}\nproposedPrefixes: {}\nids:\n" + entries.joinToString("") { "  - $it\n" },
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

    /** Kandidaten (Kennung, Quelle, Aussage), alle belegt mit `locator` im Abschnitt 1.1. */
    private fun candidates(vararg c: Triple<String, String, String>) {
        write(
            "candidates.yaml",
            c.joinToString("") { (id, source, text) ->
                "- {id: $id, source: $source, section: \"1.1\", quote: alpha, statement: \"$text\"}\n"
            },
        )
        write(
            "verified.yaml",
            c.joinToString("") { (id, _, _) -> "- {candidate: $id, verdict: belegt, reason: R., locator: $locator}\n" },
        )
    }

    private fun report() = RunFiles.yaml.readTree(reportFile.toFile())

    private fun failure(entry: String): String {
        write("fact-ids.yaml", "prefixes: {}\nproposedPrefixes: {}\nids:\n  - $entry\n")
        return assertThrows<IllegalArgumentException> { run() }.message!!
    }

    @Test
    fun `neu schreibt den Fakt im Stil der Datei und check propose ist grün`() {
        mode("neu")
        ids(entry("K-1", "F-KT-001"))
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
    fun `spec und korrektur schreibt das Werkzeug nicht, das Schema verlangt dort eine note`() {
        for ((mode, reason) in listOf("spec" to "spec (lastChange braucht note)", "korrektur" to "korrektur (Lücke)")) {
            mode(mode)
            ids(entry("K-1", "F-KT-001"))
            verified()
            val r = run()
            assertEquals(emptyList(), r.written)
            assertEquals(listOf(DraftSkipped("K-1", "F-KT-001", reason)), r.skipped)
            assertFalse(factsFile.exists())
        }
    }

    @Test
    fun `abweichend, gleich und unbekanntes change schreibt das Werkzeug nicht`() {
        mode("neu")
        verified()
        for ((change, reason) in listOf("abweichend" to "abweichend", "gleich" to "gleich", "komisch" to "change komisch unbekannt")) {
            ids(entry("K-1", "F-KT-001", change))
            assertEquals(reason, run().skipped.single().reason)
        }
        assertFalse(factsFile.exists())
    }

    @Test
    fun `die Grenze liegt bei 300 Zeichen`() {
        mode("neu")
        ids(entry("K-1", "F-KT-001"))
        verified(statement = "E" + "a".repeat(298) + ".")
        assertEquals(listOf("F-KT-001"), run().written)
        factsFile.deleteExisting()
        verified(statement = "E" + "a".repeat(299) + ".")
        assertEquals("zu lang", run().skipped.single().reason)
        assertFalse(factsFile.exists())
    }

    @Test
    fun `mehrere Einträge und Quellen, Reihenfolge, Gruppierung und gemischter Report`() {
        mode("neu")
        candidates(
            Triple("K-1", "gemSpec_KT", "Ein Terminal tut alpha."),
            Triple("K-2", "gemSpec_KT", "Ein Terminal tut beta."),
            Triple("K-3", "gemSpec_Kon", "Ein Konnektor tut gamma."),
            Triple("K-4", "gemSpec_KT", "Ein Terminal tut delta."),
        )
        ids(
            entry("K-1", "F-KT-001"),
            entry("K-2", "F-KT-009", "abweichend"),
            entry("K-3", "F-KON-001", source = "gemSpec_Kon"),
            entry("K-4", "F-KT-002"),
        )
        val r = run()
        assertEquals(listOf("F-KT-001", "F-KON-001", "F-KT-002"), r.written)
        assertEquals(listOf(DraftSkipped("K-2", "F-KT-009", "abweichend")), r.skipped)
        val kt = factsFile.readText()
        assertEquals(listOf("F-KT-001", "F-KT-002"), Regex("- id: (\\S+)").findAll(kt).map { it.groupValues[1] }.toList())
        assertTrue(kt.indexOf("alpha") < kt.indexOf("delta") && "gamma" !in kt)
        assertTrue("- id: F-KON-001" in konFile.readText() && "gamma" in konFile.readText())
        val saved = report()
        assertEquals(listOf("F-KT-001", "F-KON-001", "F-KT-002"), saved["written"].map { it.asText() })
        assertEquals("K-2", saved["skipped"][0]["candidate"].asText())
        assertEquals("F-KT-009", saved["skipped"][0]["id"].asText())
        assertEquals("abweichend", saved["skipped"][0]["reason"].asText())
        assertEquals(1, saved["skipped"].size())
        assertEquals("", problems("propose").lines().filter { "F-KT-" in it }.joinToString("\n"))
        assertEquals(
            setOf("gemSpec_KT.yaml", "gemSpec_Kon.yaml", "gemSpec_Beispiel.yaml"),
            factsFile.parent
                .listDirectoryEntries()
                .map { it.name }
                .toSet(),
        )
    }

    @Test
    fun `eine doppelte ID im Lauf schreibt einen Block, der zweite Eintrag wird gemeldet`() {
        mode("neu")
        candidates(Triple("K-1", "gemSpec_KT", "Ein Terminal tut alpha."), Triple("K-2", "gemSpec_KT", "Ein Terminal tut beta."))
        ids(entry("K-1", "F-KT-001"), entry("K-2", "F-KT-001"))
        val r = run()
        assertEquals(listOf("F-KT-001"), r.written)
        assertEquals(listOf(DraftSkipped("K-2", "F-KT-001", "ID doppelt")), r.skipped)
        assertEquals(1, Regex("- id: F-KT-001").findAll(factsFile.readText()).count())
    }

    @Test
    fun `Wiederholung schreibt nichts doppelt, meldet die Fakten wieder als geschrieben und lässt den Bestand byteweise`() {
        mode("neu")
        ids(entry("K-1", "F-KT-001"))
        verified()
        run()
        val first = factsFile.readText()
        val firstReport = reportFile.readText()
        val again = run()
        assertEquals(listOf("F-KT-001"), again.written)
        assertEquals(emptyList(), again.skipped)
        assertEquals(first, factsFile.readText())
        assertEquals(firstReport, reportFile.readText())
    }

    @Test
    fun `vorhandene ID mit anderer Aussage bleibt unberührt und steht als vorhanden im Report`() {
        mode("neu")
        ids(entry("K-1", "F-KT-001"))
        verified()
        val old =
            "- id: F-KT-001\n  source: gemSpec_KT\n  section: \"1.1\"\n  statement: Ein Terminal tut etwas anderes.\n" +
                "  revision: 1\n  lastChange: {type: neu, date: 2026-12-01}\n"
        factsFile.parent.createDirectories()
        factsFile.writeText(old)
        val r = run()
        assertEquals(emptyList(), r.written)
        assertEquals("vorhanden", r.skipped.single().reason)
        assertEquals(old, factsFile.readText())
    }

    @Test
    fun `Bestand ohne Zeilenumbruch am Ende bleibt erhalten, der neue Fakt hängt dahinter`() {
        mode("neu")
        factsFile.parent.createDirectories()
        val old =
            "- id: F-KT-000\n  source: gemSpec_KT\n  section: \"0\"\n  statement: Ein Terminal tut null.\n" +
                "  revision: 1\n  lastChange: {type: neu, date: 2026-12-01}"
        factsFile.writeText(old)
        ids(entry("K-1", "F-KT-001"))
        verified()
        run()
        val text = factsFile.readText()
        assertTrue(text.startsWith("$old\n- id: F-KT-001\n"), text)
        assertEquals("", problems("propose"))
    }

    @Test
    fun `eine leere Fakt-Datei bekommt den Block ohne Vorspann`() {
        mode("neu")
        factsFile.parent.createDirectories()
        factsFile.writeText("")
        ids(entry("K-1", "F-KT-001"))
        verified()
        assertEquals(listOf("F-KT-001"), run().written)
        assertTrue(factsFile.readText().startsWith("- id: F-KT-001\n"))
    }

    @Test
    fun `Sonderzeichen in der Aussage überstehen YAML als Text und unverändert`() {
        val statements =
            listOf(
                "Ein Terminal tut alpha: beta.",
                "Ein Terminal tut \"alpha\" und beta.",
                "Ein Terminal tut 'alpha'.",
                "Ein Terminal tut alpha # beta.",
                "\"Ein\" Terminal tut alpha.",
                "- Ein Terminal tut alpha.",
                "[Ein] Terminal tut alpha.",
                "Ein Terminal tut a\\b.",
                "Ja.",
                "Ein Terminal tut ä, ö und ü.",
                "yes",
                "No",
                "null",
                "2026-12-13",
                "1.5",
                "0x1F",
                "Ein Terminal tut alpha. ",
                " Ein Terminal tut alpha.",
                "Ein Terminal\ntut alpha.",
                "Ein Terminal\ttut alpha.",
                "Ein Terminal tut\u0001alpha.",
                "Ein Terminal tut\u2028alpha.",
                "Ein Terminal tut\u0085alpha.",
            )
        for (s in statements) {
            val block = DraftFacts.block("F-KT-001", kept(s, locator), date)
            val statement = RunFiles.yaml.readTree(block)[0]["statement"]
            assertTrue(statement.isTextual, "$s: ${statement.nodeType}")
            assertEquals(s, statement.asText(), block)
            assertEquals(
                listOf("id", "source", "section", "statement", "locator", "revision", "lastChange"),
                RunFiles.yaml
                    .readTree(block)[0]
                    .fieldNames()
                    .asSequence()
                    .toList(),
            )
        }
    }

    @Test
    fun `locator mit Sonderzeichen überlebt YAML, page bleibt Zahl, ein Text bleibt Text`() {
        val block =
            DraftFacts.block(
                "F-KT-001",
                kept(
                    "Ein Terminal tut alpha.",
                    "{link: \"https://x/y\", keyword: \"SOLL NICHT\", requirement: \"A 1:\", page: \"7\", section: \"a\\\"b\"}",
                ),
                date,
            )
        val loc = RunFiles.yaml.readTree(block)[0]["locator"]
        assertEquals(listOf("section", "page", "requirement", "keyword", "link"), loc.fieldNames().asSequence().toList())
        assertEquals("a\"b", loc["section"].asText())
        assertTrue(loc["page"].isTextual && loc["page"].asText() == "7")
        assertEquals("A 1:", loc["requirement"].asText())
        assertEquals("SOLL NICHT", loc["keyword"].asText())
        assertTrue("keyword: SOLL NICHT," in block, block)
        val number =
            RunFiles.yaml.readTree(
                DraftFacts.block("F-KT-001", kept("Ein Terminal tut alpha.", "{page: 7, anchor: null}"), date),
            )
        assertTrue(number[0]["locator"]["page"].isIntegralNumber)
        assertFalse("anchor" in number[0]["locator"].fieldNames().asSequence().toList())
    }

    @Test
    fun `ohne oder mit leerem locator entfällt die Zeile`() {
        for (loc in listOf(null, "{}")) {
            val block = DraftFacts.block("F-KT-001", kept("Ein Terminal tut alpha.", loc), date)
            assertFalse("locator" in block, block)
        }
    }

    @Test
    fun `ein Kandidat ohne Beleg wird gemeldet, nicht geschrieben`() {
        mode("neu")
        ids(entry("K-9", "F-KT-009"))
        assertEquals(listOf(DraftSkipped("K-9", "F-KT-009", "kein belegter Kandidat")), run().skipped)
        write("verified.yaml", "- {candidate: K-1, verdict: nicht_belegt, reason: R.}\n")
        ids(entry("K-1", "F-KT-001"))
        assertEquals("kein belegter Kandidat", run().skipped.single().reason)
        assertFalse(factsFile.exists())
    }

    @Test
    fun `ein Lauf ohne Einträge schreibt einen leeren Report`() {
        mode("neu")
        write("fact-ids.yaml", "prefixes: {}\nproposedPrefixes: {}\nids: []\n")
        assertEquals(DraftReport(emptyList(), emptyList()), run())
        assertEquals(0, report()["written"].size())
        assertFalse(factsFile.exists())
    }

    @Test
    fun `fact-ids yaml fehlt, ist leer oder unvollständig ist ein Fehler ohne Report`() {
        mode("neu")
        verified()
        root.resolve("runs/r1/fact-ids.yaml").deleteExisting()
        assertTrue(assertThrows<IllegalArgumentException> { run() }.message!!.contains("fact-ids.yaml fehlt"))
        write("fact-ids.yaml", "")
        assertThrows<Exception> { run() }
        write("fact-ids.yaml", "prefixes: {}\nproposedPrefixes: {}\nids:\n  - {candidate: K-1, id: F-KT-001, source: gemSpec_KT}\n")
        assertThrows<Exception> { run() }
        assertFalse(reportFile.exists())
        assertFalse(factsFile.exists())
    }

    @Test
    fun `eine defekte Fakt-Datei bricht ab, nichts wird geändert und kein Report geschrieben`() {
        mode("neu")
        verified()
        ids(entry("K-1", "F-KT-001"))
        factsFile.parent.createDirectories()
        factsFile.writeText("::: kaputt: [")
        assertThrows<Exception> { run() }
        assertEquals("::: kaputt: [", factsFile.readText())
        assertFalse(reportFile.exists())
    }

    @Test
    fun `Quelle und ID aus fact-ids yaml werden geprüft, bevor ein Pfad entsteht`() {
        mode("neu")
        verified()
        assertTrue("ungültige Quellen-ID" in failure(entry("K-1", "F-KT-001", source = "../../x")))
        assertTrue("ungültige Fakt-ID" in failure("{candidate: K-1, id: \"F-KT-001\\n  evil: 1\", source: gemSpec_KT, change: neu}"))
        assertTrue("Quelle weicht von candidates.yaml ab" in failure(entry("K-1", "F-KT-001", source = "gemSpec_Kon")))
        assertFalse(konFile.exists())
    }

    @Test
    fun `ein ungültiger zweiter Eintrag lässt den ersten ungeschrieben, es bleiben weder Dateien noch Reste`() {
        mode("neu")
        candidates(Triple("K-1", "gemSpec_KT", "Ein Terminal tut alpha."), Triple("K-2", "gemSpec_Kon", "Ein Konnektor tut gamma."))
        write(
            "fact-ids.yaml",
            "prefixes: {}\nproposedPrefixes: {}\nids:\n  - ${entry(
                "K-1",
                "F-KT-001",
            )}\n  - ${entry("K-2", "F-KON-001", source = "../x")}\n",
        )
        assertThrows<IllegalArgumentException> { run() }
        assertFalse(factsFile.exists())
        assertFalse(reportFile.exists())
        assertEquals(listOf("gemSpec_Beispiel.yaml"), root.resolve("data/facts").listDirectoryEntries().map { it.name })
    }

    private fun kept(
        statement: String,
        locator: String?,
    ) = KeptCandidate("K-1", "gemSpec_KT", "1.1", "alpha", statement, locator?.let { RunFiles.yaml.readTree(it) })
}
