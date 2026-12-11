package de.tiregelwerk.sync.propose.pruefung

import de.tiregelwerk.sync.ablauf.pruefung.CheckTestBase
import de.tiregelwerk.sync.ablauf.pruefung.PROPOSAL
import org.junit.jupiter.api.Test
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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

    private fun sources(
        old: String,
        new: String,
    ) = write("sources.yaml", "sources:\n- {id: gemSpec_KT, oldVersion: $old, newVersion: $new, status: geändert}\n")

    @Test
    fun `spec abweichend bei gleicher Version ist kein spec und gehört in proposal`() {
        mode("spec")
        sources("3.17.1", "3.17.1")
        ids(entry("K-1", "F-KT-001", "abweichend", "F-KT-002"))
        facts(fact("F-KT-001", text = "Alt."))
        assertTrue("hat keine neue Version, abweichend ist kein spec" in check(), check())
        assertTrue("## Folgelauf\n\nKeine." in PROPOSAL)
        write("proposal.md", PROPOSAL.replace("## Folgelauf\n\nKeine.", "## Folgelauf\n\nK-1: abweichend, korrektur-Lauf."))
        assertEquals("", check())
    }

    @Test
    fun `gleiche Version, aber neuer Fakt und entfallen stehen trotzdem in data, wird gemeldet`() {
        mode("spec")
        sources("3.17.1", "3.17.1")
        ids(entry("K-1", "F-KT-001", "abweichend", "F-KT-002"))
        write("proposal.md", PROPOSAL.replace("## Folgelauf\n\nKeine.", "## Folgelauf\n\nK-1: abweichend, korrektur-Lauf."))
        facts(fact("F-KT-001", text = "Alt.", status = "entfallen"), fact("F-KT-002", type = "spec"))
        assertTrue("neuer Fakt und entfallen gehören nicht in diesen spec-Lauf" in check(), check())
    }

    @Test
    fun `ohne passenden sources-Eintrag oder mit leerer Version gilt spec wie bisher`() {
        mode("spec")
        ids(entry("K-1", "F-KT-001", "abweichend", "F-KT-002"))
        facts(fact("F-KT-001", text = "Alt."))
        val cases =
            listOf(
                "sources:\n- {id: gemSpec_X, oldVersion: 1.0.0, newVersion: 1.0.0}\n",
                "sources:\n- {id: gemSpec_KT, newVersion: 3.17.1}\n",
                "sources:\n- {id: gemSpec_KT, oldVersion: 3.17.1}\n",
                "sources:\n- {id: gemSpec_KT, oldVersion: ~, newVersion: ~}\n",
                "sources:\n- {id: gemSpec_KT, oldVersion: \"\", newVersion: \"\"}\n",
                "sources:\n- {id: gemSpec_KT, oldVersion: 3.17.1, newVersion: 3.18.0}\n",
            )
        for (yaml in cases) {
            write("sources.yaml", yaml)
            assertTrue("Fakt F-KT-002 fehlt" in check(), "$yaml: ${check()}")
        }
    }

    @Test
    fun `Version als YAML-Zahl und mit Leerraum zählt als gleich`() {
        mode("spec")
        ids(entry("K-1", "F-KT-001", "abweichend", "F-KT-002"))
        facts(fact("F-KT-001", text = "Alt."))
        for ((old, new) in listOf("3.17" to "3.17", "\" 3.17.1\"" to "3.17.1")) {
            sources(old, new)
            assertTrue("hat keine neue Version" in check(), "$old $new: ${check()}")
        }
    }

    @Test
    fun `ein kaputtes sources yaml wird einmal gemeldet`() {
        mode("spec")
        ids(entry("K-1", "F-KT-001", "abweichend", "F-KT-002"), entry("K-2", "F-KT-003", "abweichend", "F-KT-004"))
        facts(fact("F-KT-001", text = "Alt."), fact("F-KT-003", text = "Alt."))
        write("sources.yaml", "sources: [\n")
        assertEquals(1, check().lines().count { "sources.yaml" in it }, check())
    }

    @Test
    fun `gleiche Version betrifft nur spec, korrektur und neu bleiben wie bisher`() {
        sources("3.17.1", "3.17.1")
        ids(entry("K-1", "F-KT-001", "abweichend", "F-KT-009"))
        facts(fact("F-KT-001", type = "neu"))
        mode("korrektur")
        assertTrue("keine neue Version" !in check(), check())
        mode("neu")
        assertTrue("keine neue Version" !in check(), check())
    }

    @Test
    fun `spec abweichend bei neuer Version verlangt weiter neuen Fakt und alten entfallen`() {
        mode("spec")
        sources("3.17.1", "3.18.0")
        ids(entry("K-1", "F-KT-001", "abweichend", "F-KT-002"))
        facts(fact("F-KT-001", text = "Alt."))
        val p = check()
        assertTrue("Fakt F-KT-002 fehlt" in p, p)
        assertTrue("alter Fakt F-KT-001 hat nicht den Status entfallen" in p, p)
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
    fun `Nennung in Fakten- oder Belegtabelle entschuldigt keinen fehlenden Fakt`() {
        ids(entry("K-1", "F-KT-001", "neu"))
        facts()
        write("proposal.md", PROPOSAL.replace("## Modell-Einträge\n\nKeine.", "## Modell-Einträge\n\n| kt | neu | F-KT-001 |"))
        assertTrue("Fakt F-KT-001 fehlt" in check(), check())
    }

    @Test
    fun `unbekannter change-Wert, ungültiges YAML in data und nicht vergebene ID ohne neue IDs`() {
        ids(entry("K-1", "F-KT-001", "neuu"))
        assertTrue("change muss neu, gleich oder abweichend sein (ist: neuu)" in check(), check())
        ids(entry("K-1", "F-KT-001", "neu"))
        root.resolve("data/facts").createDirectories()
        root.resolve("data/facts/gemSpec_KT.yaml").writeText("- id: F-KT-001\n  statement: a: b\n")
        assertTrue(check().startsWith("data/facts/gemSpec_KT.yaml:"), check())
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
        write(
            "fact-ids.yaml",
            "prefixes: {gemSpec_KT: KT}\nproposedPrefixes: {gemSpec_KT: KT}\nids:\n  - ${entry("K-1", "F-KT-001", "gleich")}\n",
        )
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

    @Test
    fun `Nennung im Codeblock zählt nicht`() {
        ids(entry("K-1", "F-KT-001", "neu"))
        facts()
        write("proposal.md", PROPOSAL.replace("## Folgelauf\n\nKeine.", "## Folgelauf\n\n```\nK-1 Weggelassen\n```"))
        assertTrue("Fakt F-KT-001 fehlt" in check(), check())
    }

    @Test
    fun `belegter Kandidat ohne Eintrag und doppelte Einträge in fact-ids`() {
        write("candidates.yaml", candidate("K-1") + candidate("K-2"))
        write("verified.yaml", "- {candidate: K-1, verdict: belegt, reason: R.}\n- {candidate: K-2, verdict: belegt, reason: R.}\n")
        ids(entry("K-1", "F-KT-001", "neu"), entry("K-1", "F-KT-001", "neu"))
        facts(fact("F-KT-001"))
        val p = check()
        assertTrue("K-2 ist belegt, hat aber keinen Eintrag" in p, p)
        assertTrue("K-1 doppelt" in p, p)
        assertTrue("ID F-KT-001 mehrfach vergeben" in p, p)
    }

    @Test
    fun `gleich verlangt den unveränderten Bestandsfakt`() {
        ids(entry("K-1", "F-KT-001", "gleich"))
        facts()
        assertTrue("Bestandsfakt F-KT-001 fehlt" in check(), check())
        facts(fact("F-KT-001", text = "Anders."))
        assertTrue("Bestandsfakt F-KT-001 ist nicht mehr unverändert" in check(), check())
        facts(fact("F-KT-001"))
        assertEquals("", check())
    }

    @Test
    fun `Modus neu ignoriert abweichend, unbekannter change wird gemeldet`() {
        ids(entry("K-1", "F-KT-001", "abweichend", "F-KT-002"))
        facts(fact("F-KT-001", text = "Alt."))
        assertEquals("", check())
        ids(entry("K-1", "F-KT-001", "neuu"))
        assertTrue("change muss neu, gleich oder abweichend sein (ist: neuu)" in check(), check())
    }

    @Test
    fun `Pfad in source, in proposedPrefixes und unbelegter Kandidat`() {
        write(
            "fact-ids.yaml",
            "prefixes: {}\nproposedPrefixes: {}\nids:\n  - {candidate: K-1, id: F-KT-001, source: \"../x\", change: neu}\n",
        )
        assertTrue("ungültige Quellen-ID ../x" in check(), check())
        write("fact-ids.yaml", "proposedPrefixes: {\"../x\": KT}\nids: []\n")
        assertTrue("proposedPrefixes: ungültige Quellen-ID ../x" in check(), check())
        ids(entry("K-9", "F-KT-001", "neu"))
        assertTrue("K-9 (F-KT-001) ist kein belegter Kandidat" in check(), check())
        write("fact-ids.yaml", "ids:\n  - {candidate: K-1, id: F-KT-001, source: gemSpec_Kon, change: neu}\n")
        assertTrue("source gemSpec_Kon weicht von candidates.yaml ab (gemSpec_KT)" in check(), check())
    }

    @Test
    fun `spec abweichend ohne newId und mit fehlendem altem Fakt`() {
        mode("spec")
        ids(entry("K-1", "F-KT-001", "abweichend"))
        facts(fact("F-KT-001", status = "entfallen"))
        assertTrue("newId fehlt bei abweichend" in check(), check())
        ids(entry("K-1", "F-KT-001", "abweichend", "F-KT-002"))
        facts(fact("F-KT-002", type = "spec"))
        assertTrue("alter Fakt F-KT-001 fehlt" in check(), check())
    }

    @Test
    fun `korrektur abweichend berichtigt braucht lastChange korrektur`() {
        mode("korrektur")
        ids(entry("K-1", "F-KT-001", "abweichend", "F-KT-009"))
        facts(fact("F-KT-001", type = "neu"))
        assertTrue("lastChange.type von F-KT-001 ist neu, der Lauf hat den Modus korrektur" in check(), check())
    }

    @Test
    fun `locator aus located yaml, wenn verified keinen hat, und Fakt ohne locator`() {
        ids(entry("K-1", "F-KT-001", "neu"))
        write("located.yaml", "results:\n  - {candidate: K-1, status: gefunden, locator: $locator}\n")
        facts(fact("F-KT-001", loc = "{section: \"1.1\", requirement: A_2, keyword: SOLL}"))
        assertTrue("locator von F-KT-001 weicht von verified.yaml ab (requirement, keyword)" in check(), check())
        facts("- id: F-KT-001\n  statement: \"$statement\"\n  lastChange: {type: neu, date: 2026-12-02}\n")
        assertTrue("locator von F-KT-001 weicht von verified.yaml ab" in check(), check())
    }

    @Test
    fun `Überschrift im Codeblock zählt nicht, vertauschte Reihenfolge schon`() {
        write("proposal.md", PROPOSAL.replace("## Fakten\n\nKeine.", "## Fakten\n\n```\n## Fremd\n```\n"))
        assertEquals("", check())
        write(
            "proposal.md",
            PROPOSAL.replace("## Geklärt", "## TMP").replace("## Folgelauf", "## Geklärt").replace("## TMP", "## Folgelauf"),
        )
        assertTrue("Überschriften (##) müssen" in check(), check())
    }

    @Test
    fun `fehlende Eingabedatei heißt Datei fehlt`() {
        rd.resolve("verified.yaml").toFile().delete()
        assertFailsWith<java.nio.file.NoSuchFileException> { check() }
    }
}
