package de.tiregelwerk.sync.propose.umsetzung

import de.tiregelwerk.sync.ablauf.pruefung.CheckTestBase
import de.tiregelwerk.validate.DataLint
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `draft-facts` in den Modi `spec` und `korrektur`: feste `note`, alter Fakt `entfallen`, Lücke als Entwurf; der Rest bleibt beim `bearbeiter`. */
class DraftFactsModesTest : CheckTestBase() {
    private val date = LocalDate.of(2026, 12, 13)
    private val locator = "{section: \"1.1\", requirement: A_1, keyword: MUSS}"
    private val factsFile get() = root.resolve("data/facts/gemSpec_KT.yaml")
    private val oldStatement = "Ein Terminal tut alt."
    private val newStatement = "Ein Terminal tut neu."

    @BeforeEach
    fun withoutFacts() {
        factsFile.deleteExisting()
    }

    private fun mode(mode: String) = write("auftrag.yaml", "mode: $mode\narea: Test\nkeywords: [a, b, c]\n")

    private fun ids(
        id: String,
        change: String,
        newId: String? = null,
    ) = write(
        "fact-ids.yaml",
        "prefixes: {gemSpec_KT: KT}\nproposedPrefixes: {}\nids:\n" +
            "  - {candidate: K-1, id: $id, source: gemSpec_KT, change: $change${newId?.let { ", newId: $it" } ?: ""}}\n",
    )

    private fun verified(statement: String = newStatement) =
        write(
            "verified.yaml",
            "- {candidate: K-1, verdict: teilweise, reason: R., locator: $locator, suggestedStatement: \"$statement\"}\n",
        )

    private fun sources(
        status: String,
        old: String? = "1.0",
        new: String = "2.0",
    ) = write(
        "sources.yaml",
        "sources:\n  - {id: gemSpec_KT, ${old?.let { "oldVersion: $it, " } ?: ""}newVersion: \"$new\", status: $status}\n",
    )

    private fun scope(inScope: Boolean = true) =
        write("scope.yaml", "mode: korrektur\nsources:\n" + (if (inScope) "  - {id: gemSpec_KT, url: x}\n" else "") + "entries: []\n")

    /** Ein Fakt im Bestand im Stil der Dateien. */
    private fun old(
        id: String = "F-KT-001",
        statement: String = oldStatement,
        revision: Int = 2,
        status: String? = null,
        withLocator: Boolean = true,
    ) = "- id: $id\n  source: gemSpec_KT\n  section: \"1.1\"\n  statement: $statement\n" +
        (status?.let { "  status: $it\n" } ?: "") +
        (if (withLocator) "  locator: {section: \"1.1\", requirement: A_1, keyword: MUSS}\n" else "") +
        "  revision: $revision\n  lastChange: {type: neu, date: 2026-12-01}\n"

    private fun existing(text: String) {
        factsFile.parent.createDirectories()
        factsFile.writeText(text)
    }

    private fun run() = DraftFacts.run(root, "r1", date)

    private fun lintFindings() = DataLint.check(root).filter { it.file.endsWith("gemSpec_KT.yaml") }

    @Test
    fun `spec mit neuer Version schreibt den Fakt mit type spec und fester note`() {
        mode("spec")
        sources("geändert")
        ids("F-KT-001", "neu")
        verified()
        val r = run()
        assertEquals(DraftReport(listOf("F-KT-001"), emptyList(), emptyList()), r)
        assertTrue(
            "  lastChange: {type: spec, date: 2026-12-13, note: Neu in Version 2.0.}\n" in factsFile.readText(),
            factsFile.readText(),
        )
        assertEquals("", problems("propose"))
        assertEquals(emptyList(), lintFindings())
    }

    @Test
    fun `spec ohne sources yaml gilt als neue Version, die note nennt dann keine Zahl`() {
        mode("spec")
        ids("F-KT-001", "neu")
        verified()
        assertEquals(listOf("F-KT-001"), run().written)
        assertTrue("note: Neu in der neuen Version.}" in factsFile.readText())
    }

    @Test
    fun `spec bei gleicher Version schreibt nichts, weder neu noch abweichend`() {
        mode("spec")
        sources("geändert", old = "2.0")
        verified()
        existing(old())
        for ((change, newId) in listOf("neu" to null, "abweichend" to "F-KT-002")) {
            ids("F-KT-001", change, newId)
            assertEquals("spec ohne neue Version", run().skipped.single().reason)
        }
        assertEquals(old(), factsFile.readText())
    }

    @Test
    fun `spec abweichend schreibt den neuen Fakt und setzt den alten entfallen`() {
        mode("spec")
        sources("geändert")
        existing(old())
        ids("F-KT-001", "abweichend", "F-KT-002")
        verified()
        val r = run()
        assertEquals(DraftReport(listOf("F-KT-002"), emptyList(), listOf("F-KT-001")), r)
        assertEquals(
            "- id: F-KT-001\n  source: gemSpec_KT\n  section: \"1.1\"\n  statement: $oldStatement\n  status: entfallen\n" +
                "  locator: {section: \"1.1\", requirement: A_1, keyword: MUSS}\n  revision: 3\n" +
                "  lastChange: {type: spec, date: 2026-12-13, note: Ersetzt durch F-KT-002 in Version 2.0.}\n" +
                "- id: F-KT-002\n  source: gemSpec_KT\n  section: \"1.1\"\n  statement: $newStatement\n" +
                "  locator: {section: \"1.1\", requirement: A_1, keyword: MUSS}\n  revision: 1\n" +
                "  lastChange: {type: spec, date: 2026-12-13, note: Ersetzt F-KT-001 in Version 2.0.}\n",
            factsFile.readText(),
        )
        assertEquals("", problems("propose"))
        assertEquals(emptyList(), lintFindings())
    }

    @Test
    fun `die Wiederholung verändert nichts und meldet beide Fakten wieder`() {
        mode("spec")
        sources("geändert")
        existing(old())
        ids("F-KT-001", "abweichend", "F-KT-002")
        verified()
        run()
        val first = factsFile.readText()
        assertEquals(DraftReport(listOf("F-KT-002"), emptyList(), listOf("F-KT-001")), run())
        assertEquals(first, factsFile.readText())
    }

    @Test
    fun `ein alter Fakt mit status wird umgeschrieben, ohne locator steht status vor revision, andere Fakten bleiben`() {
        mode("spec")
        sources("geändert")
        val first = old(id = "F-KT-001", statement = "Ein Terminal tut eins.")
        val second = old(id = "F-KT-003", status = "bestätigt", withLocator = false, revision = 7)
        val third = old(id = "F-KT-004", statement = "Ein Terminal tut vier.")
        existing(first + second + third)
        ids("F-KT-003", "abweichend", "F-KT-005")
        verified()
        run()
        val text = factsFile.readText()
        assertTrue(text.startsWith(first), text)
        assertTrue(text.contains(third), text)
        assertTrue(
            "- id: F-KT-003\n  source: gemSpec_KT\n  section: \"1.1\"\n  statement: $oldStatement\n  status: entfallen\n  revision: 8\n" in
                text,
            text,
        )
        assertEquals(1, Regex("status:").findAll(text.substringAfter("F-KT-003").substringBefore("F-KT-004")).count())
    }

    @Test
    fun `ein alter Fakt, der fehlt oder eine unerwartete Form hat, bricht ab, ohne Datei und Report zu ändern`() {
        mode("spec")
        sources("geändert")
        ids("F-KT-001", "abweichend", "F-KT-002")
        verified()
        existing(old(id = "F-KT-009"))
        assertTrue(assertThrows<IllegalArgumentException> { run() }.message!!.contains("alter Fakt F-KT-001 fehlt"))
        for (
        broken in
        listOf(
            old().replace("  revision: 2\n", ""),
            old().replace("  lastChange: {type: neu, date: 2026-12-01}\n", "  lastChange:\n    type: neu\n"),
            old() + "  revision: 9\n",
        )
        ) {
            existing(broken)
            assertTrue(assertThrows<IllegalArgumentException> { run() }.message!!.contains("nicht die erwartete Form"))
            assertEquals(broken, factsFile.readText())
        }
        assertFalse(root.resolve("runs/r1/${DraftFacts.OUTPUT}").exists())
        assertEquals(
            listOf("gemSpec_Beispiel.yaml", "gemSpec_KT.yaml"),
            factsFile.parent
                .listDirectoryEntries()
                .map { it.name }
                .sorted(),
        )
    }

    @Test
    fun `abweichend ohne newId oder mit ungültiger newId ist ein Fehler`() {
        mode("spec")
        sources("geändert")
        verified()
        existing(old())
        ids("F-KT-001", "abweichend")
        assertTrue(assertThrows<IllegalArgumentException> { run() }.message!!.contains("newId fehlt bei abweichend"))
        ids("F-KT-001", "abweichend", "x/../y")
        assertTrue(assertThrows<IllegalArgumentException> { run() }.message!!.contains("ungültige neue Fakt-ID"))
        assertEquals(old(), factsFile.readText())
    }

    @Test
    fun `eine Version mit Sonderzeichen kommt nicht in die Datei`() {
        mode("spec")
        ids("F-KT-001", "neu")
        verified()
        sources("geändert", new = "2.0\\nx: y")
        assertTrue(assertThrows<IllegalArgumentException> { run() }.message!!.contains("unzulässige Zeichen"))
        sources("geändert", new = "2 0")
        assertThrows<IllegalArgumentException> { run() }
        assertFalse(factsFile.exists())
    }

    @Test
    fun `korrektur schreibt die Lücke mit revision 1 und fester note, check propose ist grün`() {
        mode("korrektur")
        sources("unverändert", old = "2.0")
        scope()
        ids("F-KT-001", "neu")
        verified()
        assertEquals(DraftReport(listOf("F-KT-001"), emptyList(), emptyList()), run())
        val text = factsFile.readText()
        assertTrue(
            "  revision: 1\n  lastChange: {type: korrektur, date: 2026-12-13, note: Lücke aus unveränderter Quelle gefüllt.}\n" in text,
            text,
        )
        assertEquals("", problems("propose"))
        assertEquals(emptyList(), lintFindings())
    }

    @Test
    fun `korrektur schreibt nichts, wenn die Quelle nicht unverändert ist, fehlt oder nicht im Scope steht`() {
        mode("korrektur")
        ids("F-KT-001", "neu")
        verified()
        scope()
        assertEquals("Quelle nicht unverändert", run().skipped.single().reason)
        sources("geändert")
        assertEquals("Quelle nicht unverändert", run().skipped.single().reason)
        sources("unverändert")
        scope(inScope = false)
        assertEquals("Quelle nicht im Scope", run().skipped.single().reason)
        write("scope.yaml", "mode: korrektur\nsources: []\nentries: []\n")
        assertEquals("Quelle nicht im Scope", run().skipped.single().reason)
        root.resolve("runs/r1/scope.yaml").deleteExisting()
        assertEquals("Quelle nicht im Scope", run().skipped.single().reason)
        assertFalse(factsFile.exists())
    }

    @Test
    fun `korrektur berichtigt nichts, abweichend und gleich bleiben beim Agenten, zu lang auch`() {
        mode("korrektur")
        sources("unverändert")
        scope()
        existing(old())
        verified()
        ids("F-KT-001", "abweichend", "F-KT-002")
        assertEquals("abweichend", run().skipped.single().reason)
        ids("F-KT-001", "gleich")
        assertEquals("gleich", run().skipped.single().reason)
        ids("F-KT-003", "neu")
        verified("E" + "a".repeat(299) + ".")
        assertEquals("zu lang", run().skipped.single().reason)
        assertEquals(old(), factsFile.readText())
    }

    @Test
    fun `retire setzt nur den gemeinten Block und lässt den Rest byteweise`() {
        val text = old(id = "F-KT-001") + old(id = "F-KT-002")
        val out = DraftFacts.retire(text, "F-KT-002", "Ersetzt durch F-KT-009 in Version 2.0.", date)!!
        assertTrue(out.startsWith(old(id = "F-KT-001")), out)
        assertTrue(
            out.endsWith("  revision: 3\n  lastChange: {type: spec, date: 2026-12-13, note: Ersetzt durch F-KT-009 in Version 2.0.}\n"),
            out,
        )
        assertNull(DraftFacts.retire(out, "F-KT-002", "x", date))
        assertTrue(assertThrows<IllegalArgumentException> { DraftFacts.retire(text, "F-KT-003", "x", date) }.message!!.contains("fehlt"))
    }
}
