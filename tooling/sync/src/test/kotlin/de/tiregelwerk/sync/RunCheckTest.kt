package de.tiregelwerk.sync

import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Issue #67: Ausgaben der Agent-Schritte werden sofort geprüft. */
class RunCheckTest {
    @TempDir
    lateinit var root: Path

    private lateinit var rd: Path

    private fun candidate(
        id: String,
        statement: String = "Ein Terminal tut alpha.",
        section: String = "\"1.1\"",
    ) = "- {id: $id, source: gemSpec_KT, section: $section, quote: alpha, statement: \"$statement\"}\n"

    private fun write(
        name: String,
        text: String,
    ) = rd.resolve(name).writeText(text)

    private fun problems(step: String) = RunCheck.problems(root, "r1", step).joinToString("\n")

    @BeforeEach
    fun setup() {
        rd = root.resolve("runs/r1").also { it.createDirectories() }
        root.resolve("rules").createDirectories()
        root.resolve("rules/vocabulary.yaml").writeText(
            "terms:\n  - {term: eHealth-Kartenterminal, aliasOnly: [KT]}\nforbiddenKeywords: [MUSS]\n",
        )
        write("candidates.yaml", candidate("K-1"))
        write("coverage.yaml", "read:\n  - {source: gemSpec_KT, section: \"1.1\"}\nrejected: []\n")
        write("verified.yaml", "- {candidate: K-1, verdict: belegt, reason: Steht da.}\n")
        write("triage.yaml", "mode: neu\nkeywords: [a]\n")
    }

    @Test
    fun `gültige Ausgaben haben keine Meldung`() {
        RunCheck.STEPS.forEach { assertEquals("", problems(it), it) }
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
    fun `Pflichtfelder, Werte und Bezüge in verified`() {
        write("candidates.yaml", candidate("K-1") + candidate("K-2") + candidate("K-3"))
        write(
            "verified.yaml",
            "- {candidate: K-1, verdict: teilweise, questions: [{q: x}]}\n" +
                "- {candidate: K-9, verdict: ja, reason: R.}\n- {verdict: belegt}\n",
        )
        val p = problems("verify")
        listOf(
            "K-1: reason fehlt",
            "K-1: suggestedStatement fehlt",
            "questions.class",
            "K-9 steht nicht in candidates.yaml",
            "unbekanntes verdict ja",
            "Eintrag ohne candidate",
            "ohne Urteil: K-2, K-3",
        ).forEach { assertTrue(it in p, "$it fehlt in:\n$p") }
    }

    @Test
    fun `nicht auffindbare Kandidaten brauchen kein Urteil`() {
        write("candidates.yaml", candidate("K-1") + candidate("K-2"))
        write("located.yaml", "results:\n  - {candidate: K-2, status: nicht_auffindbar}\n")
        assertEquals("", problems("verify"))
    }

    @Test
    fun `unquotierte Abschnittsnummer, doppelte ID und fehlende Abdeckung in extract`() {
        write("candidates.yaml", candidate("K-1", section = "4.10") + candidate("K-1"))
        write("coverage.yaml", "read:\n  - {source: gemSpec_KT}\n")
        val p = problems("extract")
        listOf("K-1: section fehlt oder ist kein Text", "Kandidat K-1 doppelt", "read 1: section").forEach {
            assertTrue(it in p, "$it fehlt in:\n$p")
        }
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
    fun `Befehl check liefert Exit 0, 1 bei Meldungen und 3 ohne Datei`() {
        fun exit(step: String) =
            run(
                listOf("check", "--run", "r1", "--step", step, "--root", root.toString()),
                PrintStream(ByteArrayOutputStream()),
                PrintStream(ByteArrayOutputStream()),
            )
        assertEquals(0, exit("verify"))
        assertEquals(1, exit("propose"))
        write("verified.yaml", "- {candidate: K-1}\n")
        assertEquals(1, exit("verify"))
        rd.resolve("verified.yaml").toFile().delete()
        assertEquals(3, exit("verify"))
    }
}
