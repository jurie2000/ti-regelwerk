package de.tiregelwerk.sync.propose.umsetzung

import de.tiregelwerk.sync.run
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.PrintStream
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** P-013: Fakt-IDs vergibt ein Werkzeug, deterministisch und unabhängig von der Reihenfolge der Kandidaten. */
class AssignIdsTest {
    @TempDir
    lateinit var root: Path

    private lateinit var rd: Path

    private val s11 = "A_1 - Eins\nEin Terminal MUSS alpha tun.\nA_2 - Zwei\nEin Terminal MUSS beta tun.\n"
    private val s12 = "A_3 - Drei\nEin Terminal MUSS gamma tun.\n"

    private val candidates =
        listOf(
            "K-1" to Triple("1.2", "MUSS gamma tun", "Das Terminal tut gamma."),
            "K-2" to Triple("1.1", "MUSS beta tun", "Das Terminal tut beta."),
            "K-3" to Triple("1.1", "MUSS alpha tun", "Das Terminal tut alpha."),
        )

    @BeforeEach
    fun setup() {
        rd = root.resolve("runs/r1").also { it.createDirectories() }
        val text = rd.resolve("text/gemSpec_KT").also { it.createDirectories() }
        text.resolve("toc.yaml").writeText(
            "sections:\n" +
                "  - {number: \"1.1\", title: A, chars: 10, file: \"1.1.txt\"}\n" +
                "  - {number: \"1.2\", title: B, chars: 10, file: \"1.2.txt\"}\n",
        )
        text.resolve("1.1.txt").writeText(s11)
        text.resolve("1.2.txt").writeText(s12)
        write(candidates)
    }

    private fun write(
        cands: List<Pair<String, Triple<String, String, String>>>,
        verdict: (String) -> String = { "belegt" },
        requirement: (String) -> String? = { mapOf("K-1" to "A_3", "K-2" to "A_2", "K-3" to "A_1")[it] },
    ) {
        rd.resolve("candidates.yaml").writeText(
            cands.joinToString("") { (id, c) ->
                "- {id: $id, source: gemSpec_KT, section: \"${c.first}\", quote: \"${c.second}\", statement: \"${c.third}\"}\n"
            },
        )
        rd.resolve("verified.yaml").writeText(
            cands.joinToString("") { (id, _) ->
                "- {candidate: $id, verdict: ${verdict(id)}, reason: Test., " +
                    "suggestedStatement: ${cands.toMap().getValue(id).third}}\n"
            },
        )
        rd.resolve("located.yaml").writeText(
            "results:\n" +
                cands.joinToString("") { (id, c) ->
                    val req = requirement(id)?.let { ", requirement: $it" }.orEmpty()
                    "  - {candidate: $id, status: gefunden, locator: {section: \"${c.first}\"$req}}\n"
                },
        )
    }

    private fun facts(text: String) {
        root.resolve("data/facts").createDirectories()
        root.resolve("data/facts/gemSpec_KT.yaml").writeText(text)
    }

    private fun source(
        id: String,
        prefix: String?,
    ) {
        root.resolve("data/sources").createDirectories()
        root.resolve("data/sources/$id.yaml").writeText("id: $id\n" + (prefix?.let { "factPrefix: $it\n" } ?: ""))
    }

    private fun ids() = AssignIds.run(root, "r1").ids.associate { it.candidate to it.id }

    private fun fail() = assertThrows<IllegalArgumentException> { AssignIds.run(root, "r1") }.message!!

    @Test
    fun `IDs folgen Abschnitt und Position im Text, nicht der Kandidatenreihenfolge`() {
        assertEquals(mapOf("K-1" to "F-KT-003", "K-2" to "F-KT-002", "K-3" to "F-KT-001"), ids())
        val result = AssignIds.run(root, "r1")
        assertEquals(listOf("K-3", "K-2", "K-1"), result.ids.map { it.candidate })
        assertEquals(mapOf("gemSpec_KT" to "KT"), result.prefixes)
        assertEquals(mapOf("gemSpec_KT" to "KT"), result.proposedPrefixes)
        assertTrue(result.ids.all { it.change == "neu" && it.source == "gemSpec_KT" })
        assertTrue(rd.resolve("fact-ids.yaml").readText().contains("id: F-KT-001"))
    }

    @Test
    fun `gemischte Reihenfolge der Kandidaten ergibt dieselbe Zuordnung Aussage zu ID`() {
        val first = ids()
        val file = rd.resolve("fact-ids.yaml").readText()
        write(candidates.reversed())
        assertEquals(first, ids())
        assertEquals(file, rd.resolve("fact-ids.yaml").readText())
        write(listOf(candidates[1], candidates[2], candidates[0]))
        assertEquals(first, ids())
        assertEquals(file, rd.resolve("fact-ids.yaml").readText())
    }

    /**
     * Issue #41: Ein zweiter Lauf liefert dieselben Anforderungen mit anderen Kandidaten-IDs, anderer Reihenfolge und
     * anderer Formulierung, wie es bei einem LLM vorkommt. Die Fakt-IDs aus dem ersten Lauf bleiben erhalten.
     */
    @Test
    fun `zweiter Lauf mit anders nummerierten, sortierten und formulierten Kandidaten behält die Fakt-IDs`() {
        val first = AssignIds.run(root, "r1").ids
        val requirementOf = mapOf("K-1" to "A_3", "K-2" to "A_2", "K-3" to "A_1")
        val statementOf = candidates.toMap().mapValues { it.value.third }
        facts(
            first.joinToString("") {
                "- {id: ${it.id}, source: gemSpec_KT, section: \"${candidates.toMap().getValue(it.candidate).first}\", " +
                    "statement: \"${statementOf.getValue(it.candidate)}\", revision: 1, " +
                    "locator: {requirement: ${requirementOf.getValue(it.candidate)}}}\n"
            },
        )
        write(
            listOf(
                "X-7" to Triple("1.2", "MUSS gamma tun", "Das Terminal tut gamma."),
                "X-5" to Triple("1.1", "MUSS alpha tun", "Das Kartenterminal führt alpha aus."),
                "X-6" to Triple("1.1", "MUSS beta tun", "Das  Terminal   tut beta."),
            ),
            requirement = { mapOf("X-7" to "A_3", "X-6" to "A_2", "X-5" to "A_1")[it] },
        )
        val second = AssignIds.run(root, "r1").ids.associateBy { it.candidate }
        assertEquals(
            mapOf("X-5" to "F-KT-001", "X-6" to "F-KT-002", "X-7" to "F-KT-003"),
            second.mapValues { it.value.id },
        )
        assertEquals(mapOf("X-5" to "abweichend", "X-6" to "gleich", "X-7" to "gleich"), second.mapValues { it.value.change })
    }

    @Test
    fun `bei gleicher Position entscheidet die Kandidaten-ID, ohne Fundstelle im Text steht der Kandidat am Ende`() {
        write(
            listOf(
                "K-9" to Triple("1.1", "nicht im Text", "Neun."),
                "K-8" to Triple("1.1", "nicht im Text", "Acht."),
                "K-7" to Triple("1.1", "MUSS alpha tun", "Sieben."),
            ),
            requirement = { null },
        )
        assertEquals(mapOf("K-7" to "F-KT-001", "K-8" to "F-KT-002", "K-9" to "F-KT-003"), ids())
    }

    @Test
    fun `neue IDs beginnen hinter der höchsten vorhandenen Nummer`() {
        facts(
            "- {id: F-KT-007, source: gemSpec_KT, section: \"9.9\", statement: Alt., revision: 1, status: entfallen}\n" +
                "- {id: F-OTHER-050, source: x, section: \"1\", statement: Fremd., revision: 1}\n",
        )
        assertEquals(mapOf("K-1" to "F-KT-010", "K-2" to "F-KT-009", "K-3" to "F-KT-008"), ids())
    }

    @Test
    fun `gleiche Anforderung im gleichen Abschnitt behält die ID, gleich bei gleicher Aussage mit normalisiertem Leerraum`() {
        facts(
            "- {id: F-KT-005, source: gemSpec_KT, section: \"1.1\", statement: \"Das  Terminal tut\\n alpha.\", revision: 1, " +
                "locator: {requirement: A_1}}\n",
        )
        val result = AssignIds.run(root, "r1")
        val alpha = result.ids.first { it.candidate == "K-3" }
        assertEquals("F-KT-005", alpha.id)
        assertEquals("gleich", alpha.change)
        assertNull(alpha.newId)
        assertEquals(listOf("F-KT-006", "F-KT-007"), result.ids.filter { it.candidate != "K-3" }.map { it.id })
    }

    @Test
    fun `abweichende Aussage behält die ID, nennt change abweichend und eine frische newId`() {
        facts(
            "- {id: F-KT-002, source: gemSpec_KT, section: \"1.1\", statement: Etwas anderes., revision: 1, " +
                "locator: {requirement: A_2}}\n",
        )
        val result = AssignIds.run(root, "r1")
        val e = result.ids.first { it.candidate == "K-2" }
        assertEquals("F-KT-002", e.id)
        assertEquals("abweichend", e.change)
        assertEquals("F-KT-004", e.newId)
        val all = result.ids.flatMap { listOfNotNull(it.id, it.newId) }
        assertEquals(all.size, all.toSet().size, "keine ID doppelt: $all")
        assertTrue("newId: F-KT-004" in rd.resolve("fact-ids.yaml").readText())
    }

    @Test
    fun `andere Fassung der Anforderung ist ein neuer Fakt`() {
        facts(
            "- {id: F-KT-001, source: gemSpec_KT, section: \"1.1\", statement: \"Das Terminal tut alpha.\", revision: 1, " +
                "locator: {requirement: A_1-02}}\n",
        )
        val e = AssignIds.run(root, "r1").ids.first { it.candidate == "K-3" }
        assertEquals("neu", e.change)
        assertEquals("F-KT-002", e.id)
    }

    @Test
    fun `gleiche Anforderung in anderem Abschnitt ist neu`() {
        facts(
            "- {id: F-KT-001, source: gemSpec_KT, section: \"1.2\", statement: \"Das Terminal tut alpha.\", revision: 1, " +
                "locator: {requirement: A_1}}\n",
        )
        assertEquals(
            "neu",
            AssignIds
                .run(root, "r1")
                .ids
                .first { it.candidate == "K-3" }
                .change,
        )
    }

    @Test
    fun `Fließtext ohne Anforderungs-ID ist nur bei gleichem Abschnitt und gleicher Aussage gleich, sonst neu`() {
        facts(
            "- {id: F-KT-004, source: gemSpec_KT, section: \"1.1\", statement: \"Das Terminal tut alpha.\", revision: 1}\n" +
                "- {id: F-KT-005, source: gemSpec_KT, section: \"1.1\", statement: \"Das Terminal tut beta anders.\", revision: 1}\n",
        )
        write(candidates, requirement = { null })
        val byCandidate = AssignIds.run(root, "r1").ids.associateBy { it.candidate }
        assertEquals("F-KT-004" to "gleich", byCandidate.getValue("K-3").let { it.id to it.change })
        assertEquals("F-KT-006" to "neu", byCandidate.getValue("K-2").let { it.id to it.change })
        assertEquals("neu", byCandidate.getValue("K-1").change)
    }

    @Test
    fun `eine bestehende ID wird nur einmal vergeben`() {
        facts("- {id: F-KT-001, source: gemSpec_KT, section: \"1.1\", statement: \"Das Terminal tut alpha.\", revision: 1}\n")
        write(
            listOf(
                "K-1" to Triple("1.1", "MUSS alpha tun", "Das Terminal tut alpha."),
                "K-2" to Triple("1.1", "MUSS alpha tun", "Das Terminal tut alpha."),
            ),
            requirement = { null },
        )
        assertEquals(
            listOf("F-KT-001" to "gleich", "F-KT-002" to "neu"),
            AssignIds.run(root, "r1").ids.map { it.id to it.change },
        )
    }

    @Test
    fun `nicht belegte, widersprüchliche und unbeurteilte Kandidaten bekommen keine ID, teilweise schon`() {
        rd.resolve("verified.yaml").writeText(
            "- {candidate: K-1, verdict: nicht_belegt, reason: T.}\n" +
                "- {candidate: K-2, verdict: teilweise, reason: T., suggestedStatement: Gekürzt.}\n" +
                "- {candidate: K-3, verdict: widersprüchlich, reason: T.}\n",
        )
        assertEquals(mapOf("K-2" to "F-KT-001"), ids())
        rd.resolve("verified.yaml").writeText("- {candidate: K-1, verdict: belegt, reason: T.}\n")
        assertEquals(mapOf("K-1" to "F-KT-001"), ids())
    }

    @Test
    fun `bei teilweise zählt der vorgeschlagene Satz für den Vergleich mit dem Bestand`() {
        facts("- {id: F-KT-001, source: gemSpec_KT, section: \"1.1\", statement: Gekürzt., revision: 1, locator: {requirement: A_1}}\n")
        rd.resolve("verified.yaml").writeText(
            "- {candidate: K-1, verdict: belegt, reason: T.}\n- {candidate: K-2, verdict: belegt, reason: T.}\n" +
                "- {candidate: K-3, verdict: teilweise, reason: T., suggestedStatement: Gekürzt.}\n",
        )
        val e = AssignIds.run(root, "r1").ids.first { it.candidate == "K-3" }
        assertEquals("F-KT-001" to "gleich", e.id to e.change)
    }

    @Test
    fun `factPrefix kommt aus der vorhandenen Quelle, sonst aus der Quellen-ID`() {
        source("gemSpec_KT", "KTX")
        val r = AssignIds.run(root, "r1")
        assertEquals(mapOf("gemSpec_KT" to "KTX"), r.prefixes)
        assertTrue(r.proposedPrefixes.isEmpty())
        assertTrue(r.ids.all { it.id.startsWith("F-KTX-") })
        assertEquals("KT", AssignIds.proposePrefix("gemSpec_KT"))
        assertEquals("KON", AssignIds.proposePrefix("gemSpec_Kon"))
        assertEquals("TIGATEWA", AssignIds.proposePrefix("gemSpec_TI-Gateway"))
        assertEquals("ABC", AssignIds.proposePrefix("abc"))
        assertThrows<IllegalArgumentException> { AssignIds.proposePrefix("gemSpec_X") }
    }

    @Test
    fun `Kollision des vorgeschlagenen Präfixes mit einer anderen Quelle ist ein Fehler und schreibt nichts`() {
        source("gemSpec_Andere", "KT")
        val message = fail()
        assertTrue("KT" in message && "gemSpec_Andere" in message, message)
        assertFalse(rd.resolve("fact-ids.yaml").exists())
    }

    @Test
    fun `zwei neue Quellen mit gleichem Vorschlag kollidieren`() {
        rd.resolve("candidates.yaml").writeText(
            rd.resolve("candidates.yaml").readText() + "- {id: K-4, source: gemProdT_KT, section: \"1.1\", quote: x, statement: y}\n",
        )
        rd.resolve("verified.yaml").writeText(rd.resolve("verified.yaml").readText() + "- {candidate: K-4, verdict: belegt, reason: T.}\n")
        assertTrue("kollidiert" in fail())
    }

    @Test
    fun `fehlendes Inhaltsverzeichnis, ungültige Quellen-ID und doppelte Kandidaten sind Fehler`() {
        rd.resolve("text/gemSpec_KT/toc.yaml").deleteExisting()
        assertTrue("Inhaltsverzeichnis" in fail())
        setup()
        rd.resolve("candidates.yaml").writeText("- {id: K-1, source: \"../x\", section: \"1.1\", quote: q, statement: s}\n")
        rd.resolve("verified.yaml").writeText("- {candidate: K-1, verdict: belegt, reason: T.}\n")
        assertTrue("Quellen-ID" in fail())
        setup()
        rd.resolve("candidates.yaml").writeText(rd.resolve("candidates.yaml").readText() + "- {id: K-1, source: gemSpec_KT}\n")
        assertTrue("doppelt" in fail())
    }

    @Test
    fun `fehlende Eingabedatei ist ein Lesefehler`() {
        rd.resolve("verified.yaml").deleteExisting()
        assertThrows<IOException> { AssignIds.run(root, "r1") }
    }

    @Test
    fun `Befehl assign-ids druckt je Kandidat ID und Änderung, Fehler und falscher Aufruf haben eigene Exit-Codes`() {
        val out = ByteArrayOutputStream()
        val none = PrintStream(ByteArrayOutputStream())
        assertEquals(0, run(listOf("assign-ids", "--run", "r1", "--root", root.toString()), PrintStream(out), none))
        assertTrue(out.toString().contains("K-3: F-KT-001 (neu)"), out.toString())
        assertEquals(2, run(listOf("assign-ids"), none, none))
        source("gemSpec_Andere", "KT")
        assertEquals(1, run(listOf("assign-ids", "--run", "r1", "--root", root.toString()), none, none))
    }
}
