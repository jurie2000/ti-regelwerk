package de.tiregelwerk.sync.verify.pruefung

import de.tiregelwerk.sync.ablauf.pruefung.CheckTestBase
import de.tiregelwerk.sync.gemeinsam.umsetzung.Verdicts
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

    private fun located(locator: String) = write("located.yaml", "results:\n  - {candidate: K-1, status: gefunden$locator}\n")

    @Test
    fun `locator im Urteil gleicht located yaml, fehlender locator ist erlaubt`() {
        located(", locator: {section: \"1.1\", page: 4, keyword: MUSS}")
        verified("locator: {section: \"1.1\", page: \"4\", keyword: MUSS}")
        assertEquals("", problems("verify"))
        verified("locator: {section: \"1.1\", page: 5, keyword: SOLL}")
        assertEquals("verified.yaml: K-1: locator weicht von located.yaml ab (page, keyword)", problems("verify"))
        write("verified.yaml", "- {candidate: K-1, verdict: belegt, reason: R.}\n")
        assertEquals("", problems("verify"))
    }

    @Test
    fun `ein im Urteil weggelassenes Feld des locators ist eine Abweichung`() {
        located(", locator: {section: \"1.1\", anchor: a1, requirement: A_1, link: \"https://gemspec.gematik.de/x\"}")
        verified("locator: {section: \"1.1\"}")
        assertEquals("verified.yaml: K-1: locator weicht von located.yaml ab (anchor, requirement, link)", problems("verify"))
    }

    @Test
    fun `locator ohne Eintrag in located yaml und locator ohne Objekt werden gemeldet`() {
        located("")
        verified("locator: {section: \"1.1\"}")
        assertEquals("verified.yaml: K-1: locator ohne Eintrag in located.yaml", problems("verify"))
        located(", locator: {section: \"1.1\"}")
        verified("locator: kaputt")
        assertEquals("verified.yaml: K-1: locator muss ein Objekt sein", problems("verify"))
        write("located.yaml", "x: 1\n")
        verified("locator: {section: \"1.1\"}")
        assertEquals("located.yaml: Liste `results` fehlt\nverified.yaml: K-1: locator ohne Eintrag in located.yaml", problems("verify"))
    }

    @Test
    fun `counterChecks brauchen where, finding und ein erlaubtes effect`() {
        Verdicts.EFFECTS.forEach {
            verified("counterChecks: [{where: \"4.2\", finding: F, effect: \"$it\"}]")
            assertEquals("", problems("verify"), it)
        }
        verified("counterChecks: [{where: \"4.2\", effect: egal}]")
        val p = problems("verify")
        assertTrue("counterChecks: finding fehlt" in p && "counterChecks.effect muss" in p && "(ist: egal)" in p, p)
        verified("counterChecks: [{finding: F, effect: keiner}]")
        assertEquals("verified.yaml: K-1: counterChecks: where fehlt oder ist kein Text (in Anführungszeichen setzen)", problems("verify"))
        verified("counterChecks: [{where: \"4.2\", finding: F}]")
        assertTrue("(ist: null)" in problems("verify"))
        verified("counterChecks: [x]")
        assertEquals("verified.yaml: K-1: counterChecks: Eintrag 1 muss ein Objekt sein", problems("verify"))
        verified("counterChecks: [{where: \"4.2\", finding: F, effect: keiner}, x, 7]")
        assertEquals(
            "verified.yaml: K-1: counterChecks: Eintrag 2 muss ein Objekt sein\nverified.yaml: K-1: counterChecks: Eintrag 3 muss ein Objekt sein",
            problems("verify"),
        )
        verified("counterChecks: ja")
        assertEquals("verified.yaml: K-1: counterChecks muss eine Liste sein", problems("verify"))
    }

    @Test
    fun `Fragen brauchen answer bei beantwortet und quelle_fehlt, blocking nur bei entscheidung`() {
        verified("questions: [{q: A, class: beantwortet, answer: \"Abschnitt 4.1.\"}, {q: B, class: entscheidung, blocking: nein}]")
        assertEquals("", problems("verify"))
        verified("questions: [{q: A, class: entscheidung, blocking: ja}]")
        assertEquals("", problems("verify"))
        verified("questions: [{q: A, class: beantwortet}]")
        assertEquals(
            "verified.yaml: K-1: questions (beantwortet): answer fehlt oder ist kein Text (in Anführungszeichen setzen)",
            problems("verify"),
        )
        verified("questions: [{q: A, class: quelle_fehlt}]")
        assertEquals(
            "verified.yaml: K-1: questions (quelle_fehlt): answer fehlt oder ist kein Text (in Anführungszeichen setzen)",
            problems("verify"),
        )
        verified("questions: [{q: A, class: entscheidung}]")
        assertTrue("questions.blocking muss ja, nein sein (ist: null)" in problems("verify"))
        verified("questions: [{q: A, class: entscheidung, blocking: vielleicht}]")
        assertTrue("(ist: vielleicht)" in problems("verify"))
        verified("questions: [{q: A, class: beantwortet, answer: X., blocking: nein}]")
        assertEquals("verified.yaml: K-1: questions.blocking gibt es nur bei entscheidung", problems("verify"))
        verified("questions: [{class: entscheidung, blocking: ja}]")
        assertTrue("questions: q fehlt" in problems("verify"))
        verified("questions: [{q: A, class: entscheidng, blocking: ja}]")
        assertEquals(1, problems("verify").lines().size, problems("verify"))
        verified("questions: [x]")
        assertEquals("verified.yaml: K-1: questions: Eintrag 1 muss ein Objekt sein", problems("verify"))
    }

    @Test
    fun `followUp braucht Quelle, Abschnitt, Zitat und Aussage mit Datenlint`() {
        verified("followUp: [{source: gemSpec_KT, section: \"2\", quote: Q, statement: \"Ein Terminal tut beta.\"}]")
        assertEquals("", problems("verify"))
        verified("followUp: [{quote: Q}]")
        assertEquals(
            listOf(
                "source",
                "section",
                "statement",
            ).map { "verified.yaml: K-1: followUp: $it fehlt oder ist kein Text (in Anführungszeichen setzen)" },
            problems("verify").lines(),
        )
        verified("followUp: [{source: gemSpec_KT, section: \"2\", quote: Q, statement: \"Das KT tut beta.\"}]")
        assertEquals(
            "verified.yaml: K-1: followUp: statement Abkürzung 'KT' nur in aliases, im Text den name verwenden",
            problems("verify"),
        )
        verified("followUp: [{source: s, section: \"1\", quote: Q, statement: \"Ein Terminal tut ${"alpha ".repeat(60)}.\"}]")
        assertTrue("followUp: statement länger als 300 Zeichen" in problems("verify"), problems("verify"))
        verified("followUp: x")
        assertEquals("verified.yaml: K-1: followUp muss eine Liste sein", problems("verify"))
    }

    @Test
    fun `defektes located yaml wird genau einmal gemeldet`() {
        write("candidates.yaml", candidate("K-1") + candidate("K-2"))
        write("located.yaml", "x: 1\n")
        assertEquals(1, problems("verify").lines().count { "located.yaml" in it }, problems("verify"))
    }
}
