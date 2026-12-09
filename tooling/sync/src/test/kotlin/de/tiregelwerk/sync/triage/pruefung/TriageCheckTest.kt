package de.tiregelwerk.sync.triage.pruefung

import de.tiregelwerk.sync.ablauf.pruefung.CheckStep
import de.tiregelwerk.sync.ablauf.pruefung.CheckTestBase
import de.tiregelwerk.sync.ablauf.pruefung.RunCheck
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.FileNotFoundException
import java.nio.file.NoSuchFileException
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TriageCheckTest : CheckTestBase() {
    private fun triage(yaml: String) = write("triage.yaml", yaml)

    private fun ok(
        mode: String = "korrektur",
        keywords: String = "[a, b, c]",
        ids: String = "[F-BSP-001]",
        hints: String = "[gemSpec_Beispiel]",
    ) = "mode: $mode\narea: Test\nkeywords: $keywords\nsourceHints: $hints\nids: $ids\n"

    private fun problemsFor(
        auftrag: String,
        yaml: String,
    ): String {
        auftrag(auftrag)
        triage(yaml)
        return problems("triage")
    }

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

    @Test
    fun `passende Datei hat keine Meldung`() {
        assertEquals("", problemsFor("korrektur F-BSP-001 stimmt nicht", ok()))
    }

    @Test
    fun `mode muss das erste Wort des Auftrags sein`() {
        assertContains(
            problemsFor("korrektur F-BSP-001 x", ok(mode = "spec")),
            "mode ist spec, das erste Wort des Auftrags ist korrektur",
        )
    }

    @Test
    fun `ids müssen die Kennungen des Auftrags sein`() {
        val p = problemsFor("korrektur F-BSP-001 x", ok(ids = "[]"))
        assertContains(p, "ids sind [], im Auftrag stehen [F-BSP-001] (Abhilfe: ids in triage.yaml wie im Auftrag eintragen)")
    }

    @Test
    fun `sourceHints müssen die genannten Quellen enthalten`() {
        assertContains(
            problemsFor("korrektur F-BSP-001 x", ok(hints = "[]")),
            "sourceHints enthalten nicht die im Auftrag genannten Quellen [gemSpec_Beispiel]",
        )
    }

    @Test
    fun `area fehlt`() {
        assertContains(problemsFor("korrektur F-BSP-001 x", ok().replace("area: Test", "area: \"\"")), "area fehlt")
    }

    @Test
    fun `keywords 3 bis 10, bei nur dem Modus im Auftrag keine`() {
        val auftrag = "korrektur F-BSP-001 x"

        fun words(n: Int) = (1..n).joinToString(prefix = "[", postfix = "]") { "w$it" }
        listOf(2, 11).forEach {
            assertContains(problemsFor(auftrag, ok(keywords = words(it))), "keywords sind $it, erwartet 3 bis 10")
        }
        listOf(3, 10).forEach { assertEquals("", problemsFor(auftrag, ok(keywords = words(it))), "$it") }
        assertContains(problemsFor("spec", ok("spec", words(3), "[]", "[]")), "keywords müssen leer sein")
        assertEquals("", problemsFor("spec", ok("spec", "[]", "[]", "[]")))
    }

    @Test
    fun `leere und nichttextuelle Einträge zählen nicht, Zahlen schon`() {
        val p = problemsFor("korrektur F-BSP-001 x", ok(keywords = "[\"\", a, b, \" \", {k: v}]"))
        assertContains(p, "keywords sind 2, erwartet 3 bis 10")
        assertEquals("", problemsFor("korrektur F-BSP-001 x", ok(keywords = "[1, 2, 3]")))
    }

    @Test
    fun `eine vom Script verlangte Frage darf nicht fehlen`() {
        assertContains(
            problemsFor("Kartenterminal aufnehmen", ok(mode = "neu", ids = "[]", hints = "[]")),
            "question fehlt, das Script `triage` verlangt eine Rückfrage: Modus fehlt",
        )
        triage("question: Welcher Modus?\n")
        assertEquals("", problems("triage"))
    }

    @Test
    fun `bei spec und korrektur muss jeder Dokumentname eine Quelle in data treffen, unabhängig von der Schreibweise`() {
        val p = problemsFor("spec gemSpec_Beispiel", ok("spec", ids = "[]", hints = "[gemSpec_Beispiel, gemSpec_Erfunden]"))
        assertContains(p, "sourceHint gemSpec_Erfunden trifft keine Quelle in data/")
        assertFalse("gemSpec_Beispiel trifft" in p)
        assertEquals(
            "",
            problemsFor(
                "spec gemSpec_Beispiel",
                ok("spec", ids = "[]", hints = "[gemSpec_Beispiel, GEMSPEC_BEISPIEL, beispiel-spezifikation]"),
            ),
        )
        val korrektur = problemsFor("korrektur F-BSP-001 x", ok(hints = "[gemSpec_Beispiel, gemSpec_Erfunden]"))
        assertContains(korrektur, "sourceHint gemSpec_Erfunden trifft keine Quelle in data/")
    }

    @Test
    fun `bei neu wird der Dokumentname nicht gegen data geprüft`() {
        assertEquals("", problemsFor("neu gemSpec_Erfunden", ok("neu", ids = "[]", hints = "[gemSpec_Erfunden]")))
    }

    @Test
    fun `ohne state json oder data ist das ein Dateifehler und kein stilles Überspringen`() {
        rd.resolve("state.json").toFile().delete()
        assertThrows<FileNotFoundException> { problems("triage") }
        auftrag("neu x")
        root.resolve("data").toFile().deleteRecursively()
        assertThrows<NoSuchFileException> { problems("triage") }
    }

    @Test
    fun `ohne gegenAuftrag prüft triage nur den Aufbau`() {
        auftrag("korrektur F-BSP-001 x")
        triage("mode: spec\narea: \"\"\nkeywords: [a]\n")
        assertEquals(emptyList(), RunCheck.problems(root, "r1", CheckStep.TRIAGE, gegenAuftrag = false))
        val p = RunCheck.problems(root, "r1", CheckStep.TRIAGE, gegenAuftrag = true).joinToString("\n")
        assertContains(p, "area fehlt")
        assertContains(p, "mode ist spec")
    }
}
