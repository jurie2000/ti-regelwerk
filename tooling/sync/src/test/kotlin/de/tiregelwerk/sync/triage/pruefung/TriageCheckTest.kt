package de.tiregelwerk.sync.triage.pruefung

import de.tiregelwerk.sync.ablauf.pruefung.CheckTestBase
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunStateStore
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TriageCheckTest : CheckTestBase() {
    @Test
    fun `triage braucht Modus oder Frage, selection braucht url`() {
        write("triage.yaml", "mode: beides\nids: F-1\n")
        write("selection.yaml", "selected:\n  - {reason: x}\n")
        val p = problems("triage")
        listOf("mode muss", "ids muss eine Liste", "selection.yaml: Eintrag 1: url").forEach { assertTrue(it in p, p) }
        write("triage.yaml", "question: Welcher Modus?\n")
        write("selection.yaml", "selected: []\n")
        assertEquals("", problems("triage"))
    }

    private fun withData(auftrag: String) {
        Path
            .of(
                "../model/src/test/resources/fixtures/data",
            ).toAbsolutePath()
            .normalize()
            .toFile()
            .copyRecursively(root.resolve("data").toFile())
        RunStateStore(root).update("r1", "triage", "running", auftrag = auftrag)
    }

    private fun triage(yaml: String) = write("triage.yaml", yaml)

    @Test
    fun `Inhalt gegen den Auftrag - Modus, ids, Quellen, area und Stichworte`() {
        withData("korrektur F-BSP-001 stimmt nicht")
        triage("mode: spec\narea: \"\"\nkeywords: [a]\nsourceHints: []\nids: []\n")
        val p = problems("triage")
        listOf(
            "mode ist spec, das erste Wort des Auftrags ist korrektur",
            "ids sind [], im Auftrag stehen [F-BSP-001]",
            "sourceHints enthalten nicht die im Auftrag genannten Quellen [gemSpec_Beispiel]",
            "keywords sind 1, erwartet 3 bis 10",
            "area fehlt",
        ).forEach { assertTrue(it in p, "$it in $p") }
        triage("mode: korrektur\narea: Aussage F-BSP-001\nkeywords: [a, b, c]\nsourceHints: [gemSpec_Beispiel]\nids: [F-BSP-001]\n")
        assertEquals("", problems("triage"))
    }

    @Test
    fun `eine vom Script verlangte Frage darf nicht fehlen`() {
        withData("Kartenterminal aufnehmen")
        triage("mode: neu\narea: x\nkeywords: [a, b, c]\n")
        assertTrue("question fehlt, das Script `triage` verlangt eine Rückfrage: Modus fehlt" in problems("triage"))
        triage("question: Welcher Modus?\n")
        assertEquals("", problems("triage"))
    }

    @Test
    fun `nur Modus im Auftrag verlangt leere Stichworte`() {
        withData("spec")
        triage("mode: spec\narea: alle Quellen\nkeywords: [a, b, c]\n")
        assertTrue("keywords müssen leer sein" in problems("triage"))
        triage("mode: spec\narea: alle Quellen\nkeywords: []\n")
        assertEquals("", problems("triage"))
    }

    @Test
    fun `bei spec und korrektur muss jeder Dokumentname eine Quelle in data treffen, bei neu nicht`() {
        withData("spec gemSpec_Beispiel")
        triage("mode: spec\narea: x\nkeywords: [a, b, c]\nsourceHints: [gemSpec_Beispiel, gemSpec_Erfunden]\n")
        val p = problems("triage")
        assertTrue("sourceHint gemSpec_Erfunden trifft keine Quelle in data/" in p, p)
        assertFalse("gemSpec_Beispiel trifft" in p)
        triage("mode: spec\narea: x\nkeywords: [a, b, c]\nsourceHints: [gemSpec_Beispiel, beispiel-spez]\n")
        assertEquals("", problems("triage"))
        newAuftrag("neu gemSpec_Erfunden")
        triage("mode: neu\narea: x\nkeywords: [a, b, c]\nsourceHints: [gemSpec_Erfunden]\n")
        assertEquals("", problems("triage"))
    }

    private fun newAuftrag(auftrag: String) {
        rd.resolve("state.json").toFile().delete()
        RunStateStore(root).update("r1", "triage", "running", auftrag = auftrag)
    }
}
