package de.tiregelwerk.sync.ablauf.pruefung

import de.tiregelwerk.sync.extract.pruefung.Coverage
import de.tiregelwerk.sync.propose.umsetzung.AssignIds
import de.tiregelwerk.sync.run
import de.tiregelwerk.sync.scope.umsetzung.Scope
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Issue #67: Ausgaben der Agent-Schritte werden sofort geprüft. */
class RunCheckTest : CheckTestBase() {
    @Test
    fun `gültige Ausgaben haben keine Meldung`() {
        CheckStep.entries.forEach { assertEquals("", problems(it.id), it.id) }
    }

    @Test
    fun `review prüft die Antwort des pruefer`() {
        write("review-answer.yaml", "checkliste: []\nbefunde: []\n")
        assertEquals("review-answer.yaml: checkliste ohne data/facts/gemSpec_KT.yaml", problems("review"))
    }

    @Test
    fun `unquotierter Doppelpunkt ist ungültiges YAML mit Zeilenangabe`() {
        write("verified.yaml", "- candidate: K-1\n  verdict: belegt\n  reason: Abschnitt 4: steht da\n")
        val p = problems("verify")
        assertTrue("verified.yaml: kein gültiges YAML (Zeile 3)" in p, p)
    }

    @Test
    fun `zweites YAML-Dokument wird gemeldet`() {
        write("verified.yaml", "- {candidate: K-1, verdict: belegt, reason: R.}\n---\n- {candidate: K-2}\n")
        assertTrue("mehr als ein YAML-Dokument" in problems("verify"))
    }

    @Test
    fun `Datenlint trifft Kandidaten in extract und den übernommenen Satz in verify`() {
        write("candidates.yaml", candidate("K-1", "Der Konnektor MUSS das KT prüfen"))
        val extract = problems("extract")
        listOf("muss mit Punkt enden", "Schlüsselwort 'MUSS'", "Abkürzung 'KT'").forEach { assertTrue(it in extract, extract) }
        assertTrue("Abkürzung 'KT'" in problems("verify"))
        write(
            "verified.yaml",
            "- {candidate: K-1, verdict: teilweise, reason: R., suggestedStatement: Der Konnektor prüft das Terminal.}\n",
        )
        assertEquals("", problems("verify"))
        write("verified.yaml", "- {candidate: K-1, verdict: nicht_belegt, reason: R.}\n")
        assertEquals("", problems("verify"))
    }

    @Test
    fun `Befehl check liefert Exit 0, 1 bei Meldungen und 3 ohne Datei`() {
        fun exit(step: String) =
            run(
                listOf("check", "--run", "r1", "--step", step, "--root", root.toString()),
                PrintStream(ByteArrayOutputStream()),
                PrintStream(ByteArrayOutputStream()),
            )
        assertEquals(0, exit("verify"))
        assertEquals(1, exit("validate"))
        write("verified.yaml", "- {candidate: K-1}\n")
        assertEquals(1, exit("verify"))
        rd.resolve("verified.yaml").toFile().delete()
        assertEquals(3, exit("verify"))
    }

    @Test
    fun `leere oder nur kommentierte Datei ergibt in jedem Schritt genau eine Meldung`() {
        val files =
            mapOf(
                "propose" to "fact-ids.yaml",
                "discover" to "auftrag.yaml",
                "extract" to "coverage.yaml",
                "verify" to "verified.yaml",
            )
        for (content in listOf("", "# nur Kommentar\n", "null\n")) {
            setup()
            files.forEach { (step, name) ->
                write(name, content)
                assertEquals("$name: leer", problems(step), "$step mit '$content'")
            }
        }
        setup()
        write("candidates.yaml", "")
        assertEquals("candidates.yaml: leer", problems("extract"))
        assertEquals("candidates.yaml: leer", problems("verify"))
    }

    @Test
    fun `kaputte Datei wird einmal gemeldet, ohne Folgemeldungen je Urteil`() {
        write("candidates.yaml", "a: b: c\n")
        val p = RunCheck.problems(root, "r1", CheckStep.VERIFY)
        assertEquals(1, p.size, "$p")
        assertTrue(p.single().startsWith("candidates.yaml: kein gültiges YAML"), p.single())
    }

    @Test
    fun `doppelter Schlüssel ist ein Fehler`() {
        write("verified.yaml", "- {candidate: K-1, verdict: nicht_belegt, verdict: belegt, reason: R.}\n")
        val p = problems("verify")
        assertTrue("verified.yaml: kein gültiges YAML" in p && "verdict" in p, p)
    }

    @Test
    fun `fehlende Datei heißt auch bei check und coverage Datei fehlt mit Exit 3`() {
        rd.resolve("coverage.yaml").toFile().delete()
        for (args in listOf(listOf("check", "--step", "extract"), listOf("coverage"))) {
            val err = ByteArrayOutputStream()
            val exit =
                run(args + listOf("--run", "r1", "--root", root.toString()), PrintStream(ByteArrayOutputStream()), PrintStream(err))
            assertEquals(3, exit, "$args: $err")
            assertTrue(err.toString().startsWith("Datei fehlt: ") && "coverage.yaml" in err.toString(), err.toString())
            assertTrue("state.json" !in err.toString(), err.toString())
        }
    }

    @Test
    fun `scope, coverage und assign-ids prüfen vor der Verwendung`() {
        write("selection.yaml", "selected:\n  - {reason: x}\n")
        assertContains(assertThrows<IllegalArgumentException> { Scope.run(root, "r1") }.message!!, "selection.yaml: Eintrag 1: url")
        write("candidates.yaml", candidate("K-1", section = "4.10"))
        assertTrue("K-1: section" in assertThrows<IllegalArgumentException> { Coverage.run(root, "r1") }.message!!)
        setup()
        write("verified.yaml", "- {candidate: K-1, verdict: belegt}\n")
        assertTrue("K-1: reason" in assertThrows<IllegalArgumentException> { AssignIds.run(root, "r1") }.message!!)
    }
}
