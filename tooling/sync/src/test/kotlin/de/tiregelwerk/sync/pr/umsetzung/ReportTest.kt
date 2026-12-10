package de.tiregelwerk.sync.pr.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.ProcResult
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import de.tiregelwerk.sync.gemeinsam.umsetzung.Verdicts
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** P-008a: Prüfbericht aus verified.yaml und Diff, jeder Eintrag mit Block und Link je Fakt, „Was prüfen?“ oben, Verworfenes gelistet. */
class ReportTest {
    @TempDir
    lateinit var tmp: Path

    private lateinit var repo: Path
    private val link = "https://gemspec.gematik.de/docs/gemSpec/gemSpec_Demo/gemSpec_Demo_V1.0.0/"

    private fun sh(vararg cmd: String) =
        SystemRunner
            .run(repo, cmd.toList())
            .also { check(it.exit == 0) { it.err } }
            .out
            .trim()

    @BeforeEach
    fun setup() {
        repo = tmp.resolve("repo").also { it.createDirectories() }
        Path.of("../model/src/test/resources/fixtures/data").toFile().copyRecursively(repo.resolve("data").toFile())
        sh("git", "init", "-q", "-b", "main")
        sh("git", "config", "user.email", "t@example.org")
        sh("git", "config", "user.name", "Test")
        sh("git", "add", ".")
        sh("git", "commit", "-q", "-m", "start")

        // Entwurf des bearbeiter: neue Fakten, neuer Eintrag, geänderter Bestandseintrag
        repo.resolve("data/facts/gemSpec_Demo.yaml").writeText(
            """
            - {id: F-DEMO-001, source: gemSpec_Demo, section: "4.2", statement: "Ein Terminal ist mit höchstens einem Konnektor | Zugang gepairt.", revision: 1}
            - {id: F-DEMO-002, source: gemSpec_Demo, section: "4.3", statement: "Terminal und Konnektor sprechen SICCT über das LAN, sofern der Betreiber es freigibt.", revision: 1}
            - {id: F-DEMO-003, source: gemSpec_Demo, section: "5.1", statement: "Der Konnektor speichert nichts.", revision: 1}
            """.trimIndent() + "\n",
        )
        repo.resolve("data/model/components/demo-terminal.yaml").writeText(
            """
            id: demo-terminal
            name: Demo-Kartenterminal
            kind: device
            summary: Liest Karten.
            basedOn: [F-DEMO-001, F-DEMO-002]
            status: bestätigt
            lastChange: {type: neu, date: 2026-12-07}
            """.trimIndent() + "\n",
        )
        val old = repo.resolve("data/model/components/bsp-terminal.yaml")
        old.writeText(old.readText().replace("revision: 2", "revision: 3") + "\n")

        val run = repo.resolve("runs/r1").also { it.createDirectories() }
        run.resolve("auftrag.yaml").writeText("mode: neu\narea: Demo-Kartenterminal\nkeywords: []\n")
        run.resolve("sources.yaml").writeText(
            "sources:\n" +
                "  - {id: gemSpec_Demo, url: \"$link\", resolvedUrl: \"$link\", newVersion: \"1.0.0\", " +
                "retrieved: \"2026-12-07\", status: neu}\n" +
                "  - {id: gemSpec_Kaputt, url: \"https://x/\", resolvedUrl: \"https://x/\", " +
                "retrieved: \"2026-12-07\", status: unklar, note: Version nicht auflösbar}\n",
        )
        run.resolve("candidates.yaml").writeText(
            """
            - {id: K-1, source: gemSpec_Demo, section: "4.2", quote: "mit höchstens einem Konnektor", statement: "Ein Terminal ist mit höchstens einem Konnektor | Zugang gepairt.", confidence: hoch}
            - {id: K-2, source: gemSpec_Demo, section: "4.3", quote: "SICCT über das LAN", statement: "Terminal und Konnektor sprechen SICCT über das LAN.", confidence: hoch}
            - {id: K-3, source: gemSpec_Demo, section: "5.1", quote: "gibt es nicht", statement: "Der Konnektor speichert alles.", confidence: mittel}
            - {id: K-4, source: gemSpec_Demo, section: "9.9", quote: "egal", statement: "Etwas anderes.", confidence: hoch}
            - {id: K-5, source: gemSpec_Demo, section: "4.2", quote: "Zugang gepairt", statement: "Ein Zugang ist gepairt.", confidence: mittel}
            """.trimIndent() + "\n",
        )
        run.resolve("located.yaml").writeText(
            """
            results:
              - {candidate: K-2, status: gefunden, confidence: mittel, warnings: ["mehrere Aussagen?", "Zitat mehrfach im Abschnitt", "mehrere Schlüsselwörter im Satz"]}
              - {candidate: K-5, status: gefunden, warnings: ["Zitat mehrfach im Abschnitt"]}
              - {candidate: K-4, status: nicht_auffindbar, reason: "Abschnitt 9.9 nicht im Inhaltsverzeichnis von gemSpec_Demo"}
            """.trimIndent() + "\n",
        )
        run.resolve("verified.yaml").writeText(
            """
            - candidate: K-1
              verdict: belegt
              reason: ausdrücklich
              locator: {section: "4.2", requirement: A_90001, keyword: MUSS, link: "$link#A_90001"}
              counterChecks: [{where: "4.2.3", finding: Ausnahme beim Wechsel, effect: präzisiert}]
              questions: []
            - candidate: K-2
              verdict: teilweise
              reason: nur mit Freigabe
              locator: {section: "4.3", page: 7, requirement: A_90002, keyword: SOLL, link: "$link#A_90002"}
              questions: [{q: "Gilt das auch beim TI-Gateway?", blocking: nein}]
              suggestedStatement: Terminal und Konnektor sprechen SICCT über das LAN, sofern der Betreiber es freigibt.
            - candidate: K-3
              verdict: nicht_belegt
              reason: Die Stelle sagt das Gegenteil.
            - candidate: K-5
              verdict: belegt
              reason: ok
              locator: {section: "4.2", link: "$link#4.2"}
              questions: [{q: "Gilt das immer?", blocking: ja}]
            """.trimIndent() + "\n",
        )
    }

    private fun report() = Report.build(repo, "r1")!!

    /** Kehrt die Liste in [file] um; [key] ist der Listenschlüssel, falls die Datei eine Map ist. */
    private fun reverse(
        file: String,
        key: String? = null,
    ) {
        val path = repo.resolve("runs/r1/$file")
        val tree = RunFiles.yaml.readTree(path.toFile())
        val list = (if (key == null) tree else tree[key]) as com.fasterxml.jackson.databind.node.ArrayNode
        val reversed = list.toList().reversed()
        list.removeAll()
        list.addAll(reversed)
        RunFiles.yaml.writeValue(path.toFile(), tree)
    }

    /** Issue #41: Das LLM liefert Kandidaten und Urteile in wechselnder Reihenfolge; der Bericht bleibt gleich. */
    @Test
    fun `Reihenfolge von Kandidaten, Urteilen und Fundstellen ändert den Bericht nicht`() {
        val before = report()
        reverse("candidates.yaml")
        reverse("verified.yaml")
        reverse("located.yaml", "results")
        assertEquals(before, report())
    }

    @Test
    fun `Kandidaten K-3 und K-03 ergeben in beiden Reihenfolgen denselben Bericht`() {
        val c = repo.resolve("runs/r1/candidates.yaml")
        c.writeText(
            c.readText() + "- {id: K-03, source: gemSpec_Demo, section: \"5.1\", quote: q, statement: Anderes., confidence: hoch}\n",
        )
        val v = repo.resolve("runs/r1/verified.yaml")
        v.writeText(v.readText() + "- {candidate: K-03, verdict: nicht_belegt, reason: nein}\n")
        val before = report()
        assertTrue("| K-03 | Anderes. |" in before, before)
        reverse("candidates.yaml")
        assertEquals(before, report())
    }

    @Test
    fun `Kopf nennt Modus, Bereich, Lauf, Quellen mit Version und Abrufdatum und die Zahlen`() {
        val r = report()
        assertTrue(r.startsWith("## Prüfbericht\n"))
        assertTrue(r.contains("**Modus:** neu · **Bereich:** Demo-Kartenterminal · **Lauf:** r1"))
        assertTrue(r.contains("gemSpec_Demo 1.0.0 (abgerufen 2026-12-07)"))
        assertTrue(
            r.contains("Kandidaten 5 · belegt 2 · teilweise 1 · verworfen 2 · Gegenfragen 2 (beantwortet 0, Entscheidung 2)"),
            r.lines().first { it.contains("Zahlen") },
        )
    }

    @Test
    fun `Was prüfen steht oben und nennt teilweise, Gegenfragen, mittleres Vertrauen und Fakten ohne Beleg`() {
        val r = report()
        val order =
            listOf(
                "### Was prüfen?",
                "### Einträge",
                "### Fakten ohne geänderten Eintrag",
                "### Verworfen",
                "### Offene Punkte",
            ).map {
                r.indexOf(it)
            }
        assertTrue(order.all { it >= 0 } && order == order.sorted(), "Reihenfolge: $order")
        val check = r.substring(r.indexOf("### Was prüfen?"), r.indexOf("### Einträge"))
        assertTrue(check.contains("**F-DEMO-003** hat keinen Beleg"))
        assertTrue(
            check.contains("**K-2** nur teilweise belegt, übernommen als: „Terminal und Konnektor sprechen SICCT über das LAN, sofern"),
        )
        assertTrue(check.contains("Entscheidung zu **K-2**: Gilt das auch beim TI-Gateway? (nicht blockierend)"))
        assertTrue(check.contains("Entscheidung zu **K-5**: Gilt das immer? (blockierend)"))
        // K-2: located.yaml sagt mittel (gewinnt gegen `hoch` im Kandidaten); K-5: Rückfall auf den Kandidaten.
        assertTrue(check.contains("Vertrauen „mittel“ (2): K-2, K-5"))
        assertTrue(check.contains("Mögliche Mehrfachaussage bei K-2\n"))
        assertTrue(check.contains("Warnung „Zitat mehrfach im Abschnitt“ bei K-2, K-5\n"), check)
        assertTrue(check.contains("Warnung „mehrere Schlüsselwörter im Satz“ bei K-2\n"), check)
        assertFalse(check.contains("Warnung „mehrere Aussagen?“"), check)
        assertTrue(check.indexOf("F-DEMO-003") < check.indexOf("K-2"), "Fakt ohne Beleg zuerst")
    }

    @Test
    fun `jeder Eintrag hat einen Block mit Link je Fakt, Gegenprüfung und Checkbox`() {
        val r = report()
        val block = r.substring(r.indexOf("> **`demo-terminal`"), r.indexOf("### Fakten ohne geänderten Eintrag"))
        assertTrue(block.lines().filter { it.isNotBlank() }.all { it.startsWith(">") })
        assertTrue(block.contains("> **`demo-terminal` · Demo-Kartenterminal** (neu)"))
        val rows = block.lines().filter { it.startsWith("> | F-DEMO") }
        assertEquals(2, rows.size)
        assertTrue(
            rows.all { it.contains("](https://gemspec.gematik.de/docs/gemSpec/gemSpec_Demo/gemSpec_Demo_V1.0.0/#A_9000") },
            rows.toString(),
        )
        assertTrue(rows[0].contains("[gemSpec_Demo 1.0.0, Abschnitt 4.2, A_90001 (MUSS)]"))
        assertTrue(rows[1].contains("[gemSpec_Demo 1.0.0, Abschnitt 4.3, S. 7, A_90002 (SOLL)]"))
        assertTrue(
            rows[0].contains("„mit höchstens einem Konnektor“") && rows[0].contains("| belegt |") && rows[1].contains("| teilweise |"),
        )
        assertTrue(rows[0].contains("Konnektor \\| Zugang"), "Pipe im Text ist maskiert")
        assertTrue(block.contains("> Gegenprüfung: 4.2.3 präzisiert (Ausnahme beim Wechsel)"))
        assertTrue(block.contains("> - [ ] geprüft"))
    }

    @Test
    fun `geänderter Bestandseintrag erscheint mit Änderungsart und Bestandsfakt`() {
        val r = report()
        val block =
            r.substring(
                r.indexOf("> **`bsp-terminal`"),
                r.indexOf("> **`demo-terminal`").let {
                    if (it >
                        r.indexOf("> **`bsp-terminal`")
                    ) {
                        it
                    } else {
                        r.indexOf("### Fakten ohne geänderten Eintrag")
                    }
                },
            )
        assertTrue(block.contains("(spec)"), block)
        assertTrue(block.contains("| F-BSP-001 |") && block.contains("Bestand, nicht in diesem Lauf geprüft"))
    }

    @Test
    fun `Fakt ohne Eintrag und Verworfenes sind gelistet, Gründe stehen dabei`() {
        val r = report()
        val loose = r.substring(r.indexOf("### Fakten ohne geänderten Eintrag"), r.indexOf("### Verworfen"))
        assertTrue(loose.contains("| F-DEMO-003 |") && loose.contains("ohne Beleg"))
        val rejected = r.substring(r.indexOf("### Verworfen"), r.indexOf("### Offene Punkte"))
        assertTrue(rejected.contains("| K-3 | Der Konnektor speichert alles. | nicht_belegt | Die Stelle sagt das Gegenteil. |"))
        assertTrue(
            rejected.contains("| K-4 |") &&
                rejected.contains("nicht_auffindbar") &&
                rejected.contains("Abschnitt 9.9 nicht im Inhaltsverzeichnis"),
        )
        assertTrue(r.substring(r.indexOf("### Offene Punkte")).contains("Quelle gemSpec_Kaputt übersprungen: Version nicht auflösbar"))
    }

    @Test
    fun `Abdeckung steht im Bericht und offene oder nicht gelesene Anforderungen unter Was prüfen`() {
        repo.resolve("runs/r1/coverage-result.yaml").writeText(
            """
            sources:
              - source: gemSpec_Demo
                readSections: 2
                requirements: 5
                accepted: 2
                rejected: [{id: A_3, reason: "Tabelle | ohne Aussage"}]
                open: [A_4, A_5]
                unread: [{section: "7", requirements: 3}, {section: "8.1", requirements: 1}]
            violations: []
            """.trimIndent() + "\n",
        )
        val r = report()
        val cov = r.substring(r.indexOf("### Abdeckung"), r.indexOf("### Offene Punkte"))
        assertTrue(
            cov.contains("**gemSpec_Demo**: 5 Anforderungen in gelesenen Abschnitten (2 Abschnitte), 2 aufgenommen, 1 verworfen, 2 offen"),
            cov,
        )
        assertTrue(cov.contains("verworfen: A_3: Tabelle \\| ohne Aussage") && cov.contains("offen: A_4, A_5"), cov)
        assertTrue(cov.contains("nicht gelesen: 7 (3), 8.1 (1)"), cov)
        val check = r.substring(r.indexOf("### Was prüfen?"), r.indexOf("### Einträge"))
        assertTrue(check.contains("2 Anforderungen weder aufgenommen noch verworfen (A_4, A_5)"), check)
        assertTrue(check.contains("2 Abschnitte mit 4 Anforderungen nicht gelesen (7, 8.1)"), check)
    }

    @Test
    fun `Text ohne Anforderung steht im Bericht, offene Abschnitte unter Was prüfen`() {
        repo.resolve("runs/r1/coverage-result.yaml").writeText(
            """
            sources:
              - source: gemSpec_Demo
                readSections: 3
                requirements: 1
                accepted: 1
                rejected: []
                open: []
                unread: []
                text: {sections: 3, accepted: 1, rejected: [{section: "4.1", reason: "Einleitung | ohne Aussage [x](https://e) @user"}], open: ["5"]}
            violations: []
            """.trimIndent() + "\n",
        )
        val r = report()
        val cov = r.substring(r.indexOf("### Abdeckung"), r.indexOf("### Offene Punkte"))
        assertTrue(cov.contains("  - Text ohne Anforderung: 3 Abschnitte, 1 aufgenommen, 1 verworfen, 1 offen"), cov)
        assertTrue(
            cov.contains("    - verworfen: 4.1: Einleitung \\| ohne Aussage \\[x\\]\\(https://e\\) \\@user") &&
                cov.contains("    - offen: 5"),
            cov,
        )
        val check = r.substring(r.indexOf("### Was prüfen?"), r.indexOf("### Einträge"))
        assertTrue(check.contains("1 Abschnitte mit Text ohne Anforderung weder aufgenommen noch verworfen (5)"), check)
    }

    @Test
    fun `vollständige Abdeckung erzeugt keinen Eintrag unter Was prüfen`() {
        repo.resolve("runs/r1/coverage-result.yaml").writeText(
            "sources:\n  - {source: gemSpec_Demo, readSections: 1, requirements: 1, accepted: 1, rejected: [], open: [], unread: []}\n" +
                "violations: []\n",
        )
        val r = report()
        assertTrue(r.contains("### Abdeckung"))
        assertTrue(!r.substring(r.indexOf("### Was prüfen?"), r.indexOf("### Einträge")).contains("Abdeckung"))
        assertTrue(!r.contains("Text ohne Anforderung"), "ohne text-Schlüssel keine Zeile")
    }

    @Test
    fun `Arbeitspakete im Bericht, offene Pakete unter Was prüfen`() {
        val run = repo.resolve("runs/r1")
        run.resolve("extract-input.yaml").writeText("package: 2\npackages: 3\nsections: []\n")
        run.resolve("packages.yaml").writeText(
            "keywords: [x]\npackages:\n" +
                "  - {number: 1, sections: [{source: gemSpec_Demo, section: \"4.1\"}, {source: gemSpec_Demo, section: \"4.2\"}, " +
                "{source: gemSpec_X, section: \"1|2\"}, {source: gemSpec_X, section: \"[x](https://e.example) @user\"}]}\n" +
                "  - {number: 2, sections: [{source: gemSpec_Demo, section: \"5\"}]}\n" +
                "  - {number: 3, sections: []}\n",
        )
        val r = report()
        val part = r.substring(r.indexOf("### Arbeitspakete"), r.indexOf("### Offene Punkte"))
        assertTrue(part.contains("Paket 2 von 3."), part)
        assertTrue(
            part.contains("- offen: Paket 1: gemSpec_Demo 4.1, 4.2; gemSpec_X 1\\|2, \\[x\\]\\(https://e.example\\) \\@user\n"),
            part,
        )
        assertTrue(part.contains("- offen: Paket 3: (keine Vorauswahl)\n"), part)
        assertTrue(!part.contains("Paket 2:"), part)
        val check = r.substring(r.indexOf("### Was prüfen?"), r.indexOf("### Einträge"))
        assertTrue(check.contains("Arbeitspakete: 2 weitere offen (Folgelauf mit demselben Auftrag und --paket <n>)"), check)
    }

    @Test
    fun `nach der Paket-Schleife nennt der Bericht die bearbeiteten und offenen Pakete`() {
        val run = repo.resolve("runs/r1")
        run.resolve("extract-input.yaml").writeText("package: 2\npackages: 3\nsections: []\n")
        run.resolve("packages.yaml").writeText(
            "packages:\n  - {number: 1, sections: []}\n  - {number: 2, sections: []}\n  - {number: 3, sections: [{source: s, section: \"9\"}]}\n",
        )
        run.resolve("pakete/1").createDirectories()
        run.resolve("pakete/2").createDirectories()
        val r = report()
        assertTrue(r.contains("2 von 3 Paketen bearbeitet."), r)
        assertTrue(r.contains("- offen: Paket 3: s 9\n"), r)
        assertTrue(!r.contains("- offen: Paket 1"), r)
    }

    @Test
    fun `im Schleifenlauf zählen nur abgeschlossene Pakete, extract-input yaml wird nicht gebraucht`() {
        val run = repo.resolve("runs/r1")
        run.resolve("packages.yaml").writeText(
            "packages:\n  - {number: 1, sections: []}\n  - {number: 2, sections: [{source: s, section: \"4\"}]}\n  - {number: 3, sections: []}\n",
        )
        run.resolve("pakete").createDirectories()
        assertTrue(report().contains("0 von 3 Paketen bearbeitet."), report())
        run.resolve("pakete/1").createDirectories()
        val r = report()
        assertTrue(r.contains("1 von 3 Paketen bearbeitet."), r)
        assertTrue(r.contains("- offen: Paket 2: s 4\n") && r.contains("- offen: Paket 3"), r)
    }

    @Test
    fun `übersprungene Abschnitte stehen im Bericht, Abschnitte ohne skip nicht`() {
        val run = repo.resolve("runs/r1")
        run.resolve("text/gemSpec_X").also { it.createDirectories() }.resolve("toc.yaml").writeText(
            "sections:\n  - {number: \"6\", title: Pairing, chars: 1, file: 6.txt}\n" +
                "  - {number: \"7\", title: Abbildungsverzeichnis, chars: 1, file: 7.txt, skip: Verzeichnis ohne Anforderungen}\n",
        )
        run.resolve("extract-input.yaml").writeText("package: 1\npackages: 1\nsections: []\n")
        run.resolve("packages.yaml").writeText("packages:\n  - {number: 1, sections: []}\n")
        val r = report()
        assertTrue(r.contains("- übersprungen: gemSpec_X 7 (Verzeichnis ohne Anforderungen)\n"), r)
        assertTrue(!r.contains("gemSpec_X 6"), r)
    }

    @Test
    fun `ungültiges oder unbekanntes Paket in extract-input yaml bricht mit Datei und Feld ab`() {
        val run = repo.resolve("runs/r1")
        run.resolve("packages.yaml").writeText("packages:\n  - {number: 1, sections: []}\n")
        run.resolve("extract-input.yaml").writeText("package: x\n")
        assertEquals("extract-input.yaml: package fehlt oder ist keine Zahl", assertThrows<IllegalArgumentException> { report() }.message)
        run.resolve("extract-input.yaml").writeText("package: 5\n")
        assertEquals(
            "extract-input.yaml: package steht nicht in packages.yaml",
            assertThrows<IllegalArgumentException> { report() }.message,
        )
    }

    @Test
    fun `ein einziges Paket erzeugt keinen Eintrag unter Was prüfen, ohne Dateien kein Abschnitt`() {
        assertTrue(!report().contains("Arbeitspakete"))
        val run = repo.resolve("runs/r1")
        run.resolve("packages.yaml").writeText("packages:\n  - {number: 1, sections: []}\n")
        assertTrue(!report().contains("Arbeitspakete"), "ohne extract-input.yaml kein Abschnitt")
        run.resolve("extract-input.yaml").writeText("package: 1\npackages: 1\nsections: []\n")
        val r = report()
        assertTrue(r.contains("### Arbeitspakete\n\nPaket 1 von 1.\n\n"), r)
        assertTrue(!r.substring(r.indexOf("### Was prüfen?"), r.indexOf("### Einträge")).contains("Arbeitspakete"))
    }

    @Test
    fun `ohne coverage result yaml bleibt der Bericht ohne Abdeckung`() {
        assertTrue(!report().contains("Abdeckung"))
    }

    @Test
    fun `ohne verified yaml gibt es keinen Bericht`() {
        Files.delete(repo.resolve("runs/r1/verified.yaml"))
        assertNull(Report.build(repo, "r1"))
    }

    @Test
    fun `pr hängt den Bericht an den PR-Text und legt pruefbericht md ab`() {
        repo.resolve("runs/r1/proposal.md").writeText("# Vorschlag\nText.\n")
        val calls = mutableListOf<String>()
        val runner =
            Runner { dir, cmd ->
                if (cmd[0] != "gh") {
                    SystemRunner.run(dir, cmd)
                } else {
                    if (cmd.getOrNull(1) == "pr") calls += Path.of(cmd[cmd.indexOf("--body-file") + 1]).readText()
                    ProcResult(0, if (cmd.getOrNull(2) == "list") "[{\"name\":\"neu\"}]" else "https://github.com/x/y/pull/1\n", "")
                }
            }
        // origin für den Push
        val remote = tmp.resolve("remote.git").also { it.createDirectories() }
        SystemRunner.run(remote, listOf("git", "init", "-q", "--bare"))
        sh("git", "remote", "add", "origin", remote.toString())
        val result = Pr.run(repo, "r1", runner, LocalDate.parse("2026-12-07"))
        assertEquals("https://github.com/x/y/pull/1", result.url)
        val body = calls.single()
        assertTrue(body.startsWith("# Vorschlag\nText.\n\n---\n\n## Prüfbericht"))
        assertEquals(
            repo.resolve("runs/r1/pruefbericht.md").readText().trimEnd(),
            body.substringAfter("\n\n---\n\n").trimEnd(),
        )
    }

    @Test
    fun `beantwortete Fragen stehen getrennt, Entscheidungen bleiben in Was prüfen`() {
        val f = repo.resolve("runs/r1/verified.yaml")
        val old = "questions: [{q: \"Gilt das auch beim TI-Gateway?\", blocking: nein}]"
        assertTrue(old in f.readText())
        f.writeText(
            f.readText().replace(
                old,
                "questions: [{q: \"Gilt das auch beim TI-Gateway?\", class: beantwortet, answer: \"Nein, 4.3.1 nennt nur den Konnektor.\", blocking: nein}]",
            ),
        )
        val r = report()
        assertTrue(r.contains("Gegenfragen 2 (beantwortet 1, Entscheidung 1)"), r.lines().first { it.contains("Zahlen") })
        val check = r.substring(r.indexOf("### Was prüfen?"), r.indexOf("### Einträge"))
        assertTrue("TI-Gateway" !in check, "beantwortete Frage gehört nicht in Was prüfen")
        assertTrue(check.contains("Entscheidung zu **K-5**"))
        val answered = r.substring(r.indexOf("### Vom Agent beantwortet"), r.indexOf("### Verworfen"))
        assertTrue(answered.contains("- **K-2**: Gilt das auch beim TI-Gateway? → Nein, 4.3.1 nennt nur den Konnektor."))
        assertTrue(r.contains("> Beantwortet: Gilt das auch beim TI-Gateway? → Nein, 4.3.1 nennt nur den Konnektor."))
    }

    @Test
    fun `Frage ohne class oder ohne Antwort zählt als Entscheidung`() {
        val f = repo.resolve("runs/r1/verified.yaml")
        f.writeText(f.readText().replace("blocking: nein}]", "class: beantwortet, blocking: nein}]"))
        val r = report()
        assertTrue(r.contains("(beantwortet 0, Entscheidung 2)"))
        assertTrue(!r.contains("### Vom Agent beantwortet"))
    }

    @Test
    fun `Quelle fehlt wird in der Entscheidungszeile genannt`() {
        val f = repo.resolve("runs/r1/verified.yaml")
        f.writeText(f.readText().replace("blocking: nein}]", "class: quelle_fehlt, answer: gemSpec_TI-Gateway, blocking: nein}]"))
        val check = report().let { it.substring(it.indexOf("### Was prüfen?"), it.indexOf("### Einträge")) }
        assertTrue(
            check.contains("Entscheidung zu **K-2**: Gilt das auch beim TI-Gateway? (nicht blockierend; Quelle fehlt: gemSpec_TI-Gateway)"),
        )
    }

    private fun factIds(vararg pairs: Pair<String, String>) =
        repo.resolve("runs/r1/fact-ids.yaml").writeText(
            "prefixes: {gemSpec_Demo: DEMO}\nproposedPrefixes: {}\nids:\n" +
                pairs.joinToString("") { (c, f) -> "  - {candidate: $c, id: $f, source: gemSpec_Demo, change: neu}\n" },
        )

    @Test
    fun `mit fact-ids yaml läuft die Zuordnung über die ID, auch bei gekürzter Aussage`() {
        val f = repo.resolve("data/facts/gemSpec_Demo.yaml")
        f.writeText(f.readText().replace("sofern der Betreiber es freigibt.", "mit Freigabe."))
        assertTrue("**F-DEMO-002** hat keinen Beleg" in report(), "ohne fact-ids.yaml zählt die Aussage")
        factIds("K-1" to "F-DEMO-001", "K-2" to "F-DEMO-002")
        val r = report()
        val check = r.substring(r.indexOf("### Was prüfen?"), r.indexOf("### Einträge"))
        assertTrue("**F-DEMO-002** hat keinen Beleg" !in check, check)
        assertTrue(
            check.contains(
                "**F-DEMO-002** Aussage weicht vom Kandidaten K-2 ab: „Terminal und Konnektor sprechen SICCT über das LAN, mit Freigabe.“",
            ),
            check,
        )
        assertTrue(check.contains("**F-DEMO-003** hat keinen Beleg"), "Fakt ohne ID in fact-ids.yaml bleibt ohne Beleg")
        val row = r.lines().first { it.startsWith("> | F-DEMO-002") }
        assertTrue(row.contains("A_90002") && row.contains("| teilweise |"), row)
    }

    @Test
    fun `gleiche Aussage wie der Kandidat erzeugt keine Zeile Aussage weicht ab`() {
        factIds("K-1" to "F-DEMO-001", "K-2" to "F-DEMO-002")
        assertTrue("weicht vom Kandidaten ab" !in report())
    }

    @Test
    fun `fact-ids yaml hat Vorrang vor der Aussage, eine falsche Zuordnung wird sichtbar`() {
        factIds("K-1" to "F-DEMO-003", "K-2" to "F-DEMO-002")
        val check = report().let { it.substring(it.indexOf("### Was prüfen?"), it.indexOf("### Einträge")) }
        assertTrue(check.contains("**F-DEMO-003** Aussage weicht vom Kandidaten K-1 ab"), check)
        assertTrue("**F-DEMO-001** hat keinen Beleg" in check, check)
    }

    @Test
    fun `ohne fact-ids yaml gilt der Rückfall über die Aussage`() {
        val check = report().let { it.substring(it.indexOf("### Was prüfen?"), it.indexOf("### Einträge")) }
        assertTrue("weicht vom Kandidaten ab" !in check)
        assertTrue(report().lines().first { it.startsWith("> | F-DEMO-001") }.contains("| belegt |"))
    }

    private fun checkPart() = report().let { it.substring(it.indexOf("### Was prüfen?"), it.indexOf("### Einträge")) }

    private fun editVerified(
        old: String,
        new: String,
    ) {
        val f = repo.resolve("runs/r1/verified.yaml")
        assertTrue(old in f.readText())
        f.writeText(f.readText().replace(old, new))
    }

    @Test
    fun `followUp aus verified yaml steht unter Folgelauf mit Kandidat, Quelle, Abschnitt und Aussage`() {
        editVerified(
            "  questions: []\n- candidate: K-2",
            "  questions: []\n  followUp: [{source: gemSpec_Demo, section: \"4.4\", quote: \"x\", statement: Das Terminal meldet den Zustand.}]\n- candidate: K-2",
        )
        val r = report()
        assertTrue(
            r.contains("### Folgelauf\n\n- **K-1**: gemSpec_Demo, Abschnitt 4.4: Das Terminal meldet den Zustand.\n"),
            r,
        )
        assertTrue(r.indexOf("### Folgelauf") < r.indexOf("### Offene Punkte"))
    }

    @Test
    fun `ohne followUp gibt es keinen Abschnitt Folgelauf`() {
        assertTrue("### Folgelauf" !in report())
    }

    @Test
    fun `proposal md ohne die festen Überschriften erzeugt einen Eintrag, der die fehlenden nennt`() {
        repo.resolve("runs/r1/proposal.md").writeText("# Titel\n\n## Quellen\n\n## Compare\n\n## Geklärt\n")
        val check = checkPart()
        assertTrue(
            check.contains(
                "`proposal.md` fehlt: `## Fakten`, `## Modell-Einträge`, `## Geprüft, unverändert:`, `## Folgelauf`, `## Offene Punkte`",
            ),
            check,
        )
        assertTrue("`## Quellen`" !in check && "`## Geklärt`" !in check, check)
    }

    @Test
    fun `proposal md mit allen festen Überschriften bleibt ohne Eintrag`() {
        repo.resolve("runs/r1/proposal.md").writeText(Report.PROPOSAL_HEADINGS.joinToString("\n\n") + "\n")
        assertTrue("proposal.md" !in checkPart())
    }

    @Test
    fun `ohne proposal md gibt es keinen Eintrag zu den Überschriften`() {
        assertTrue("proposal.md" !in checkPart())
    }

    @Test
    fun `effect außerhalb des festen Vokabulars ergibt eine Sammelzeile mit Kandidaten`() {
        editVerified("effect: präzisiert", "effect: ergänzt")
        val check = checkPart()
        assertTrue(check.contains("Gegenstellen mit `effect` außerhalb des festen Vokabulars (1: K-1): „ergänzt“"), check)
    }

    @Test
    fun `alle erlaubten effect-Werte erzeugen keine Sammelzeile`() {
        Verdicts.EFFECTS.forEach {
            editVerified("effect: präzisiert", "effect: $it")
            assertTrue("Vokabular" !in checkPart(), it)
            editVerified("effect: $it", "effect: präzisiert")
        }
    }
}
