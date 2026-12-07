package de.tiregelwerk.sync.verify.pruefung

import de.tiregelwerk.sync.gemeinsam.pruefung.CheckTestBase
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VerifyCheckTest : CheckTestBase() {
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
    fun `Werte aus Agent-Ausgaben stehen gekürzt und ohne Steuer- und Formatzeichen in Meldungen`() {
        val long = "x".repeat(200)
        write("verified.yaml", "- {candidate: K-1, verdict: \"a\\e[31m\\u202Eb$long\", reason: R.}\n")
        val p = problems("verify")
        assertTrue("unbekanntes verdict a [31m b" in p, p)
        assertTrue(p.none { it != '\n' && (it.isISOControl() || it == '\u202E') }, p)
        assertTrue("x".repeat(80) !in p && "…" in p, p)
    }

    @Test
    fun `fehlende Liste, doppeltes Urteil, falsche questions und Kandidat ohne id`() {
        write("verified.yaml", "urteile: []\n")
        assertTrue("verified.yaml: Liste `verified` fehlt" in problems("verify"))
        write("verified.yaml", "- {candidate: K-1, verdict: belegt, reason: R.}\n".repeat(2))
        assertEquals("verified.yaml: K-1 doppelt", problems("verify"))
        write("verified.yaml", "- {candidate: K-1, verdict: belegt, reason: R., questions: ja}\n")
        assertEquals("verified.yaml: K-1: questions muss eine Liste sein", problems("verify"))
        write("candidates.yaml", "- {source: s, section: \"1\", quote: q, statement: Ein Satz.}\n")
        assertTrue("candidates.yaml: Eintrag 1: id fehlt" in problems("extract"))
    }
}
