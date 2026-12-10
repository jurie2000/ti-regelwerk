package de.tiregelwerk.sync.verify.pruefung

import de.tiregelwerk.sync.ablauf.pruefung.CheckTestBase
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

    private fun verified(extra: String) = write("verified.yaml", "- {candidate: K-1, verdict: belegt, reason: R., $extra}\n")

    @Test
    fun `locator im Urteil gleicht located yaml, fehlender locator ist erlaubt`() {
        write("located.yaml", "results:\n  - {candidate: K-1, status: gefunden, locator: {section: \"1.1\", page: 4, keyword: MUSS}}\n")
        verified("locator: {section: \"1.1\", page: \"4\", keyword: MUSS}")
        assertEquals("", problems("verify"))
        verified("locator: {section: \"1.1\", page: 5, keyword: SOLL}")
        assertEquals("verified.yaml: K-1: locator weicht von located.yaml ab (page, keyword)", problems("verify"))
        write("verified.yaml", "- {candidate: K-1, verdict: belegt, reason: R.}\n")
        assertEquals("", problems("verify"))
    }

    @Test
    fun `counterChecks brauchen where, finding und ein erlaubtes effect`() {
        verified("counterChecks: [{where: \"4.2\", finding: F, effect: präzisiert}]")
        assertEquals("", problems("verify"))
        verified("counterChecks: [{where: \"4.2\", effect: egal}]")
        val p = problems("verify")
        assertTrue("counterChecks: finding fehlt" in p && "counterChecks.effect muss" in p, p)
        verified("counterChecks: ja")
        assertTrue("counterChecks muss eine Liste sein" in problems("verify"))
    }

    @Test
    fun `Fragen brauchen answer bei beantwortet und quelle_fehlt, blocking nur bei entscheidung`() {
        verified("questions: [{q: A, class: beantwortet, answer: \"Abschnitt 4.1.\"}, {q: B, class: entscheidung, blocking: nein}]")
        assertEquals("", problems("verify"))
        verified("questions: [{q: A, class: beantwortet}, {q: B, class: quelle_fehlt}]")
        assertTrue("answer fehlt" in problems("verify"))
        verified("questions: [{q: A, class: entscheidung}]")
        assertTrue("questions.blocking muss ja, nein sein (ist: null)" in problems("verify"))
        verified("questions: [{q: A, class: entscheidung, blocking: vielleicht}]")
        assertTrue("(ist: vielleicht)" in problems("verify"))
        verified("questions: [{q: A, class: beantwortet, answer: X., blocking: nein}]")
        assertTrue("blocking gibt es nur bei entscheidung" in problems("verify"))
        verified("questions: [{class: entscheidung, blocking: ja}]")
        assertTrue("questions: q fehlt" in problems("verify"))
    }

    @Test
    fun `followUp braucht Quelle, Abschnitt, Zitat und Aussage mit Datenlint`() {
        verified("followUp: [{source: gemSpec_KT, section: \"2\", quote: Q, statement: \"Ein Terminal tut beta.\"}]")
        assertEquals("", problems("verify"))
        verified("followUp: [{source: gemSpec_KT, section: \"2\", statement: \"Das KT tut beta.\"}]")
        val p = problems("verify")
        assertTrue("followUp: quote fehlt" in p && "followUp: statement" in p, p)
        verified("followUp: x")
        assertTrue("followUp muss eine Liste sein" in problems("verify"))
    }

    @Test
    fun `teilweise mit zu langem suggestedStatement wird gemeldet`() {
        write(
            "verified.yaml",
            "- {candidate: K-1, verdict: teilweise, reason: R., suggestedStatement: \"Ein Terminal tut ${"alpha ".repeat(60)}.\"}\n",
        )
        assertTrue("länger als 300 Zeichen" in problems("verify"), problems("verify"))
    }
}
