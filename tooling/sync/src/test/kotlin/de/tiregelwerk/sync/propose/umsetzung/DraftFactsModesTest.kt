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
            "  lastChange: {type: spec, date: 2026-12-13, note: Aus Version 2.0 übernommen.}\n" in factsFile.readText(),
            factsFile.readText(),
        )
        assertEquals("", problems("propose"))
        assertEquals(emptyList(), lintFindings())
    }

    @Test
    fun `spec ohne sources yaml oder ohne aufgelöste Version schreibt nichts`() {
        mode("spec")
        ids("F-KT-001", "neu")
        verified()
        val unklar = DraftReport(emptyList(), listOf(DraftSkipped("K-1", "F-KT-001", "Version der Quelle unklar")), emptyList())
        assertEquals(unklar, run())
        sources("unklar", new = "2.0")
        write("sources.yaml", "sources:\n  - {id: gemSpec_KT, status: unklar}\n")
        assertEquals(unklar, run())
        assertFalse(factsFile.exists())
    }

    @Test
    fun `spec bei gleicher Version schreibt nichts, weder neu noch abweichend`() {
        mode("spec")
        sources("geändert", old = "2.0")
        verified()
        existing(old())
        for ((change, newId) in listOf("neu" to null, "abweichend" to "F-KT-002")) {
            ids("F-KT-001", change, newId)
            assertEquals(DraftReport(emptyList(), listOf(DraftSkipped("K-1", "F-KT-001", "spec ohne neue Version")), emptyList()), run())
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
    fun `eine Version mit Sonderzeichen kommt nicht in die Datei, der Kandidat bleibt beim Agenten`() {
        mode("spec")
        ids("F-KT-001", "neu")
        verified()
        for (bad in listOf("2.0\\nx: y", "2 0", "a".repeat(41))) {
            sources("geändert", new = bad)
            assertEquals("Version der Quelle unklar", run().skipped.single().reason)
        }
        sources("geändert", new = "a".repeat(40))
        assertEquals(listOf("F-KT-001"), run().written)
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

    /** Ein neuer Fakt, wie ihn das Werkzeug im Modus `spec` schreibt. */
    private fun fresh(
        id: String,
        statement: String = newStatement,
        replaces: String = "F-KT-001",
    ) = "- id: $id\n  source: gemSpec_KT\n  section: \"1.1\"\n  statement: $statement\n" +
        "  locator: {section: \"1.1\", requirement: A_1, keyword: MUSS}\n  revision: 1\n" +
        "  lastChange: {type: spec, date: 2026-12-13, note: Ersetzt $replaces in Version 2.0.}\n"

    private fun retiredBlock(
        id: String = "F-KT-001",
        newId: String = "F-KT-002",
        statement: String = oldStatement,
        revision: Int = 3,
    ) = "- id: $id\n  source: gemSpec_KT\n  section: \"1.1\"\n  statement: $statement\n  status: entfallen\n" +
        "  locator: {section: \"1.1\", requirement: A_1, keyword: MUSS}\n  revision: $revision\n" +
        "  lastChange: {type: spec, date: 2026-12-13, note: Ersetzt durch $newId in Version 2.0.}\n"

    /** Kandidaten (Kennung, Quelle, Aussage), alle belegt, im Abschnitt 1.1. */
    private fun cands(vararg c: Triple<String, String, String>) {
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

    private fun idsOf(vararg entries: String) =
        write(
            "fact-ids.yaml",
            "prefixes: {gemSpec_KT: KT, gemSpec_Kon: KON}\nproposedPrefixes: {}\nids:\n" + entries.joinToString("") { "  - $it\n" },
        )

    private fun entry(
        candidate: String,
        id: String,
        change: String,
        newId: String? = null,
        source: String = "gemSpec_KT",
    ) = "{candidate: $candidate, id: $id, source: $source, change: $change${newId?.let { ", newId: $it" } ?: ""}}"

    private val reportFile get() = root.resolve("runs/r1/${DraftFacts.OUTPUT}")

    private fun noTemp() = assertEquals(emptyList(), factsFile.parent.listDirectoryEntries().filter { it.name.endsWith(".tmp") })

    @Test
    fun `neuer Fakt schon da, alter noch nicht entfallen, der Lauf zieht den alten nach`() {
        mode("spec")
        sources("geändert")
        verified()
        existing(old() + fresh("F-KT-002"))
        ids("F-KT-001", "abweichend", "F-KT-002")
        assertEquals(DraftReport(listOf("F-KT-002"), emptyList(), listOf("F-KT-001")), run())
        assertEquals(retiredBlock() + fresh("F-KT-002"), factsFile.readText())
    }

    @Test
    fun `alter Fakt schon entfallen, neuer fehlt, der Lauf hängt nur den neuen an`() {
        mode("spec")
        sources("geändert")
        verified()
        existing(retiredBlock())
        ids("F-KT-001", "abweichend", "F-KT-002")
        assertEquals(DraftReport(listOf("F-KT-002"), emptyList(), listOf("F-KT-001")), run())
        assertEquals(retiredBlock() + fresh("F-KT-002"), factsFile.readText())
    }

    @Test
    fun `neuer Fakt mit anderer Aussage vorhanden, der alte wird weder entfallen noch gemeldet`() {
        mode("spec")
        sources("geändert")
        verified()
        val text = old() + fresh("F-KT-002", statement = "Ein Terminal tut etwas ganz anderes.")
        existing(text)
        ids("F-KT-001", "abweichend", "F-KT-002")
        val r = run()
        assertEquals(DraftReport(emptyList(), listOf(DraftSkipped("K-1", "F-KT-002", "vorhanden")), emptyList()), r)
        assertEquals(text, factsFile.readText())
    }

    @Test
    fun `zwei abweichend in einer Datei setzen beide alten Fakten entfallen, die neuen folgen in der Reihenfolge`() {
        mode("spec")
        sources("geändert")
        cands(Triple("K-1", "gemSpec_KT", "Ein Terminal tut eins."), Triple("K-2", "gemSpec_KT", "Ein Terminal tut zwei."))
        existing(old("F-KT-001") + old("F-KT-002", statement = "Ein Terminal tut alt zwei."))
        idsOf(entry("K-1", "F-KT-001", "abweichend", "F-KT-003"), entry("K-2", "F-KT-002", "abweichend", "F-KT-004"))
        val r = run()
        assertEquals(DraftReport(listOf("F-KT-003", "F-KT-004"), emptyList(), listOf("F-KT-001", "F-KT-002")), r)
        val text = factsFile.readText()
        assertEquals(2, Regex("status: entfallen").findAll(text).count())
        assertEquals(
            listOf("F-KT-001", "F-KT-002", "F-KT-003", "F-KT-004"),
            Regex("- id: (\\S+)").findAll(text).map { it.groupValues[1] }.toList(),
        )
        assertEquals("", problems("propose"))
        assertEquals(emptyList(), lintFindings())
    }

    @Test
    fun `derselbe alte Fakt zweimal und eine doppelte newId schreiben jeweils nur einmal`() {
        mode("spec")
        sources("geändert")
        cands(Triple("K-1", "gemSpec_KT", "Ein Terminal tut eins."), Triple("K-2", "gemSpec_KT", "Ein Terminal tut zwei."))
        existing(old("F-KT-001") + old("F-KT-002", statement = "Ein Terminal tut alt zwei."))
        idsOf(entry("K-1", "F-KT-001", "abweichend", "F-KT-003"), entry("K-2", "F-KT-001", "abweichend", "F-KT-004"))
        val r = run()
        assertEquals(listOf("F-KT-003"), r.written)
        assertEquals(listOf("F-KT-001"), r.retired)
        assertEquals(listOf(DraftSkipped("K-2", "F-KT-004", "alter Fakt doppelt")), r.skipped)
        assertFalse("F-KT-004" in factsFile.readText())
        idsOf(entry("K-1", "F-KT-001", "abweichend", "F-KT-009"), entry("K-2", "F-KT-002", "abweichend", "F-KT-009"))
        val again = run()
        assertEquals(listOf(DraftSkipped("K-2", "F-KT-009", "ID doppelt")), again.skipped)
        assertEquals(listOf("F-KT-001"), again.retired)
    }

    @Test
    fun `zwei Quellen entscheiden je Quelle, die mit gleicher Version bleibt unberührt`() {
        mode("spec")
        write(
            "sources.yaml",
            "sources:\n  - {id: gemSpec_KT, oldVersion: \"1.0\", newVersion: \"2.0\", status: geändert}\n" +
                "  - {id: gemSpec_Kon, oldVersion: \"5.0\", newVersion: \"5.0\", status: geändert}\n",
        )
        cands(Triple("K-1", "gemSpec_KT", "Ein Terminal tut eins."), Triple("K-2", "gemSpec_Kon", "Ein Konnektor tut zwei."))
        idsOf(entry("K-1", "F-KT-001", "neu"), entry("K-2", "F-KON-001", "neu", source = "gemSpec_Kon"))
        val r = run()
        assertEquals(listOf("F-KT-001"), r.written)
        assertEquals(listOf(DraftSkipped("K-2", "F-KON-001", "spec ohne neue Version")), r.skipped)
        assertFalse(root.resolve("data/facts/gemSpec_Kon.yaml").exists())
    }

    @Test
    fun `eine kaputte zweite Datei lässt auch die erste unverändert, es bleiben keine Reste`() {
        mode("spec")
        write(
            "sources.yaml",
            "sources:\n  - {id: gemSpec_KT, oldVersion: \"1.0\", newVersion: \"2.0\", status: geändert}\n" +
                "  - {id: gemSpec_Kon, oldVersion: \"1.0\", newVersion: \"2.0\", status: geändert}\n",
        )
        cands(Triple("K-1", "gemSpec_KT", "Ein Terminal tut eins."), Triple("K-2", "gemSpec_Kon", "Ein Konnektor tut zwei."))
        val kon = root.resolve("data/facts/gemSpec_Kon.yaml")
        existing(old())
        val broken = old(id = "F-KON-001").replace("source: gemSpec_KT", "source: gemSpec_Kon").replace("  revision: 2\n", "")
        kon.writeText(broken)
        idsOf(
            entry("K-1", "F-KT-001", "abweichend", "F-KT-002"),
            entry("K-2", "F-KON-001", "abweichend", "F-KON-002", source = "gemSpec_Kon"),
        )
        assertTrue(assertThrows<IllegalArgumentException> { run() }.message!!.contains("nicht die erwartete Form"))
        assertEquals(old(), factsFile.readText())
        assertEquals(broken, kon.readText())
        assertFalse(reportFile.exists())
        noTemp()
    }

    @Test
    fun `newId gleich id ist ein Fehler`() {
        mode("spec")
        sources("geändert")
        verified()
        existing(old())
        ids("F-KT-001", "abweichend", "F-KT-001")
        assertTrue(assertThrows<IllegalArgumentException> { run() }.message!!.contains("newId gleich id"))
        assertEquals(old(), factsFile.readText())
    }

    @Test
    fun `der letzte Block ohne Zeilenumbruch bleibt heil, der neue Fakt hängt dahinter`() {
        mode("spec")
        sources("geändert")
        verified()
        existing(old().trimEnd('\n'))
        ids("F-KT-001", "abweichend", "F-KT-002")
        run()
        assertEquals(retiredBlock().trimEnd('\n') + "\n" + fresh("F-KT-002"), factsFile.readText())
    }

    @Test
    fun `retire kommt mit mehrzeiliger Aussage, status in Anführungszeichen und mit status bestätigt zurecht`() {
        val folded =
            "- id: F-KT-001\n  source: gemSpec_KT\n  section: \"1.1\"\n  statement: >-\n    Ein Terminal tut\n    alt.\n" +
                "  revision: 2\n  lastChange: {type: neu, date: 2026-12-01}\n"
        val out = DraftFacts.retire(folded, "F-KT-001", "Ersetzt durch F-KT-002 in Version 2.0.", date)!!
        assertEquals(
            "- id: F-KT-001\n  source: gemSpec_KT\n  section: \"1.1\"\n  statement: >-\n    Ein Terminal tut\n    alt.\n" +
                "  status: entfallen\n  revision: 3\n  lastChange: {type: spec, date: 2026-12-13, note: Ersetzt durch F-KT-002 in Version 2.0.}\n",
            out,
        )
        assertNull(DraftFacts.retire(old(status = "\"entfallen\""), "F-KT-001", "x", date))
        assertNull(DraftFacts.retire(old(status = "'entfallen'"), "F-KT-001", "x", date))
        assertEquals(
            retiredBlock(revision = 8),
            DraftFacts.retire(old(status = "bestätigt", revision = 7), "F-KT-001", "Ersetzt durch F-KT-002 in Version 2.0.", date),
        )
    }

    @Test
    fun `retire lehnt Blöcke ab, die nicht die Form des Lints haben, auch mit Windows-Zeilenenden`() {
        val shapes =
            listOf(
                old().replace("  statement: $oldStatement\n", ""),
                old()
                    .replace(
                        "  revision: 2\n",
                        "",
                    ).replace(
                        "  lastChange: {type: neu, date: 2026-12-01}\n",
                        "  lastChange: {type: neu, date: 2026-12-01}\n  revision: 2\n",
                    ),
                old() + "  lastChange: {type: neu, date: 2026-12-02}\n",
                old().replace("\n", "\r\n"),
            )
        for (text in shapes) assertThrows<IllegalArgumentException> { DraftFacts.retire(text, "F-KT-001", "x", date) }
    }

    @Test
    fun `eine note mit Zeichen, die das Werkzeug nicht schreibt, ist ein Fehler, die längste feste note bleibt unter 200 Zeichen`() {
        val c = KeptCandidate("K-1", "gemSpec_KT", "1.1", "alpha", "Ein Terminal tut alpha.", null)
        assertTrue(
            assertThrows<IllegalArgumentException> { DraftFacts.block("F-KT-001", c, "spec", "a: b", date) }.message!!.contains("note"),
        )
        val version = "1".repeat(40)
        mode("spec")
        sources("geändert", new = version)
        verified()
        existing(old("F-ABCDEFGH-123456789"))
        ids("F-ABCDEFGH-123456789", "abweichend", "F-ABCDEFGH-987654321")
        run()
        val notes = Regex("note: (Ersetzt[^}]*)\\}").findAll(factsFile.readText()).map { it.groupValues[1] }.toList()
        assertEquals(2, notes.size)
        assertTrue(notes.all { it.length <= 200 }, notes.toString())
    }

    @Test
    fun `kaputte sources yaml oder scope yaml lassen spec und korrektur nichts schreiben, im Modus neu werden sie nicht gelesen`() {
        verified()
        mode("spec")
        ids("F-KT-001", "neu")
        write("sources.yaml", "sources: [")
        assertThrows<Exception> { run() }
        mode("korrektur")
        write("sources.yaml", "sources:\n  - {id: gemSpec_KT, status: unverändert}\n")
        write("scope.yaml", "sources: [")
        assertThrows<Exception> { run() }
        assertFalse(factsFile.exists())
        assertFalse(reportFile.exists())
        mode("neu")
        write("sources.yaml", "sources: [")
        assertEquals(listOf("F-KT-001"), run().written)
    }

    @Test
    fun `sources yaml mit doppelter Quelle, als Wurzelliste, ohne Eintrag oder ohne newVersion`() {
        mode("spec")
        verified()
        ids("F-KT-001", "neu")
        write(
            "sources.yaml",
            "sources:\n  - {id: gemSpec_KT, oldVersion: \"1.0\", newVersion: \"2.0\"}\n  - {id: gemSpec_KT, oldVersion: \"2.0\", newVersion: \"2.0\"}\n",
        )
        assertEquals(listOf("F-KT-001"), run().written)
        factsFile.deleteExisting()
        write("sources.yaml", "- {id: gemSpec_KT, oldVersion: \"1.0\", newVersion: \"2.0\"}\n")
        assertEquals(listOf("F-KT-001"), run().written)
        factsFile.deleteExisting()
        for (text in listOf("sources:\n", "sources: []\n", "sources:\n  - {id: gemSpec_KT, oldVersion: \"1.0\"}\n")) {
            write("sources.yaml", text)
            assertEquals(DraftReport(emptyList(), listOf(DraftSkipped("K-1", "F-KT-001", "Version der Quelle unklar")), emptyList()), run())
        }
        assertFalse(factsFile.exists())
    }

    @Test
    fun `korrektur vergleicht den status der Quelle ohne Rand-Leerraum, aber genau`() {
        mode("korrektur")
        verified()
        ids("F-KT-001", "neu")
        scope()
        sources("Unverändert")
        assertEquals("Quelle nicht unverändert", run().skipped.single().reason)
        write("sources.yaml", "sources:\n  - {id: gemSpec_KT, status: \" unverändert \"}\n")
        assertEquals(listOf("F-KT-001"), run().written)
    }

    @Test
    fun `korrektur wiederholt sich ohne Änderung, eine vorhandene ID mit anderer Aussage bleibt unberührt`() {
        mode("korrektur")
        sources("unverändert")
        scope()
        ids("F-KT-001", "neu")
        verified()
        run()
        val first = factsFile.readText()
        assertEquals(DraftReport(listOf("F-KT-001"), emptyList(), emptyList()), run())
        assertEquals(first, factsFile.readText())
        existing(old())
        assertEquals(DraftReport(emptyList(), listOf(DraftSkipped("K-1", "F-KT-001", "vorhanden")), emptyList()), run())
        assertEquals(old(), factsFile.readText())
    }

    @Test
    fun `abweichend ohne aufgelöste newVersion lässt beide Fakten unberührt`() {
        mode("spec")
        verified()
        existing(old())
        ids("F-KT-001", "abweichend", "F-KT-002")
        write("sources.yaml", "sources:\n  - {id: gemSpec_KT, oldVersion: \"1.0\"}\n")
        val skipped = DraftSkipped("K-1", "F-KT-001", "Version der Quelle unklar")
        assertEquals(DraftReport(emptyList(), listOf(skipped), emptyList()), run())
        assertEquals(old(), factsFile.readText())
    }
}
