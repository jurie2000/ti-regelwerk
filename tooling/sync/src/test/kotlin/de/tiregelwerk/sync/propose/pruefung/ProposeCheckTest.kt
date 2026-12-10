package de.tiregelwerk.sync.propose.pruefung

import de.tiregelwerk.sync.ablauf.pruefung.CheckTestBase
import de.tiregelwerk.sync.ablauf.pruefung.PROPOSAL
import org.junit.jupiter.api.Test
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `check --step propose`: der Entwurf in `data/` gleicht mit `fact-ids.yaml`, `verified.yaml` und `proposal.md`. */
class ProposeCheckTest : CheckTestBase() {
    private val statement = "Ein Terminal tut alpha."
    private val locator = "{section: \"1.1\", requirement: A_1, keyword: MUSS}"

    private fun mode(mode: String) = write("auftrag.yaml", "mode: $mode\narea: Test\nkeywords: [a, b, c]\n")

    private fun ids(vararg entries: String) =
        write("fact-ids.yaml", "prefixes: {gemSpec_KT: KT}\nproposedPrefixes: {}\nids:\n" + entries.joinToString("") { "  - $it\n" })

    private fun entry(
        candidate: String,
        id: String,
        change: String,
        newId: String? = null,
    ) = "{candidate: $candidate, id: $id, source: gemSpec_KT, change: $change${newId?.let { ", newId: $it" } ?: ""}}"

    private fun fact(
        id: String,
        text: String = statement,
        type: String = "neu",
        loc: String = locator,
        status: String? = null,
    ) = "- id: $id\n  source: gemSpec_KT\n  section: \"1.1\"\n  statement: \"$text\"\n  locator: $loc\n" +
        (status?.let { "  status: $it\n" } ?: "") +
        "  revision: 1\n  lastChange: {type: $type, date: 2026-12-02}\n"

    private fun facts(vararg facts: String) {
        root.resolve("data/facts").createDirectories()
        root.resolve("data/facts/gemSpec_KT.yaml").writeText(facts.joinToString(""))
    }

    private fun verifiedWithLocator() = write("verified.yaml", "- {candidate: K-1, verdict: belegt, reason: R., locator: $locator}\n")

    private fun check() = problems("propose")

    @Test
    fun `Kandidat belegt, aber Fakt fehlt in data`() {
        ids(entry("K-1", "F-KT-001", "neu"))
        facts()
        assertEquals("K-1 (F-KT-001): Fakt F-KT-001 fehlt in data/facts/gemSpec_KT.yaml", check())
    }

    @Test
    fun `vollständiger Entwurf ist grün`() {
        ids(entry("K-1", "F-KT-001", "neu"))
        verifiedWithLocator()
        facts(fact("F-KT-001"))
        assertEquals("", check())
    }

    @Test
    fun `Aussage und locator müssen der übernommenen entsprechen`() {
        ids(entry("K-1", "F-KT-001", "neu"))
        verifiedWithLocator()
        facts(fact("F-KT-001", text = "Ein Terminal tut beta.", loc = "{section: \"1.1\", requirement: A_2, keyword: SOLL}"))
        val p = check()
        assertTrue("statement von F-KT-001 weicht von der übernommenen Aussage ab" in p, p)
        assertTrue("locator von F-KT-001 weicht von verified.yaml ab (requirement, keyword)" in p, p)
    }

    @Test
    fun `bei teilweise gilt der Vorschlag, Leerraum zählt nicht`() {
        ids(entry("K-1", "F-KT-001", "neu"))
        write("verified.yaml", "- {candidate: K-1, verdict: teilweise, reason: R., suggestedStatement: \"Ein  Terminal tut gamma.\"}\n")
        facts(fact("F-KT-001", text = "Ein Terminal tut gamma.", loc = "{section: \"1.1\"}"))
        assertEquals("", check())
    }

    @Test
    fun `lastChange type ist der Modus des Laufs`() {
        mode("spec")
        ids(entry("K-1", "F-KT-001", "neu"))
        facts(fact("F-KT-001", type = "korrektur"))
        assertTrue("lastChange.type von F-KT-001 ist korrektur, der Lauf hat den Modus spec" in check(), check())
    }

    @Test
    fun `spec abweichend verlangt neuen Fakt und alten mit Status entfallen`() {
        mode("spec")
        ids(entry("K-1", "F-KT-001", "abweichend", "F-KT-002"))
        facts(fact("F-KT-001", text = "Alt."))
        val p = check()
        assertTrue("Fakt F-KT-002 fehlt" in p, p)
        assertTrue("alter Fakt F-KT-001 hat nicht den Status entfallen" in p, p)
        facts(fact("F-KT-001", text = "Alt.", status = "entfallen"), fact("F-KT-002", type = "spec"))
        assertEquals("", check())
    }

    @Test
    fun `korrektur nimmt Lücke als Fakt oder als Nennung in proposal`() {
        mode("korrektur")
        ids(entry("K-1", "F-KT-001", "neu"))
        facts()
        assertTrue("Fakt F-KT-001 fehlt" in check(), check())
        write("proposal.md", PROPOSAL.replace("## Folgelauf\n\nKeine.", "## Folgelauf\n\nK-1: Verbindung fehlt als Eintrag."))
        assertEquals("", check())
        write("proposal.md", PROPOSAL.replace("## Folgelauf\n\nKeine.", "## Folgelauf\n\nK-10: andere Aussage."))
        assertTrue("Fakt F-KT-001 fehlt" in check(), check())
    }

    @Test
    fun `weggelassener Fakt ist ok, wenn proposal md ihn nennt`() {
        ids(entry("K-1", "F-KT-001", "neu"))
        facts()
        write("proposal.md", PROPOSAL.replace("## Fakten\n\nKeine.", "## Fakten\n\nWeggelassen als Dopplung: F-KT-001."))
        assertEquals("", check())
    }

    @Test
    fun `korrektur abweichend braucht berichtigte Aussage oder Nennung`() {
        mode("korrektur")
        ids(entry("K-1", "F-KT-001", "abweichend", "F-KT-009"))
        facts(fact("F-KT-001", text = "Alt.", type = "korrektur"))
        assertTrue("Aussage von F-KT-001 weder berichtigt noch in proposal.md genannt" in check(), check())
        facts(fact("F-KT-001", type = "korrektur"))
        assertEquals("", check())
    }

    @Test
    fun `Fakt-ID, die assign-ids nicht vergeben hat`() {
        ids(entry("K-1", "F-KT-002", "neu"))
        facts(fact("F-KT-002"), fact("F-KT-007"))
        assertTrue("F-KT-007 steht nicht in fact-ids.yaml (ID nicht vergeben)" in check(), check())
    }

    @Test
    fun `vorgeschlagener factPrefix steht in der Quelle`() {
        write("fact-ids.yaml", "prefixes: {gemSpec_KT: KT}\nproposedPrefixes: {gemSpec_KT: KT}\nids: []\n")
        root.resolve("data/sources").createDirectories()
        root.resolve("data/sources/gemSpec_KT.yaml").writeText("id: gemSpec_KT\nfactPrefix: XX\n")
        assertTrue("data/sources/gemSpec_KT.yaml: factPrefix ist XX, vorgeschlagen KT" in check(), check())
        root.resolve("data/sources/gemSpec_KT.yaml").writeText("id: gemSpec_KT\nfactPrefix: KT\n")
        assertEquals("", check())
    }

    @Test
    fun `proposal md hat genau die festen Überschriften ohne leere Abschnitte`() {
        write("proposal.md", PROPOSAL.replace("## Geklärt\n\nKeine.", "## Geklärt\n\n"))
        assertTrue("Abschnitt Geklärt ist leer" in check(), check())
        write("proposal.md", PROPOSAL.replace("### Datenmodell\n\nKeine.", "### Datenmodell\n\n"))
        assertTrue("Offene Punkte: Datenmodell ist leer" in check(), check())
        write("proposal.md", PROPOSAL.replace("## Folgelauf", "## Folge"))
        assertTrue("Überschriften (##) müssen" in check(), check())
        write("proposal.md", PROPOSAL.replace("### Quelle fehlt", "### Sonstiges"))
        assertTrue("Offene Punkte braucht genau" in check(), check())
        write("proposal.md", "## Quellen\n```\n## Fakten\n```\n")
        assertTrue("Überschriften (##) müssen" in check(), check())
    }

    @Test
    fun `fehlende proposal md und ungültiger Modus`() {
        rd.resolve("proposal.md").toFile().delete()
        assertEquals("proposal.md fehlt", check())
        mode("alles")
        assertTrue("mode muss neu, spec oder korrektur sein" in check(), check())
    }
}
