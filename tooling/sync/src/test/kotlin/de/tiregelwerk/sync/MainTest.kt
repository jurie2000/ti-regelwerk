package de.tiregelwerk.sync

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MainTest {
    @TempDir
    lateinit var root: Path

    private fun cli(vararg args: String): Triple<Int, String, String> {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code = run(args.toList(), PrintStream(out), PrintStream(err))
        return Triple(code, out.toString(), err.toString())
    }

    private fun base(vararg more: String) =
        arrayOf("run-state", "--root", root.toString(), "--run", "r1", "--step", "discover", "--status", "done", *more)

    @Test
    fun `gültiger Aufruf endet mit 0 und schreibt latest json`() {
        val (code, out, _) = cli(*base("--pr", "https://github.com/x/y/pull/3"))
        assertEquals(0, code)
        assertContains(out, "r1: running")
        assertTrue(root.resolve("runs/latest.json").exists())
    }

    @Test
    fun `der Befehl triage und der Prüfschritt triage sind entfallen`() {
        assertEquals(2, cli("triage", "--root", root.toString(), "--run", "r1").first)
        val (code, _, err) = cli("check", "--root", root.toString(), "--run", "r1", "--step", "triage")
        assertEquals(1, code)
        assertContains(err, "erlaubt: discover, extract, verify")
    }

    @Test
    fun `check step discover meldet eine unpassende Datei mit Exit 1`() {
        copyFixtureData(root)
        root.resolve("runs/r1").createDirectories()
        root.resolve("runs/r1/auftrag.yaml").writeText("mode: korrektur\narea: x\nkeywords: [a, b, c]\nids: [F-BSP-999]\n")

        val (code, _, err) = cli("check", "--root", root.toString(), "--run", "r1", "--step", "discover")

        assertEquals(1, code)
        assertContains(err, "Kennung F-BSP-999 gibt es in data/ nicht")
    }

    @Test
    fun `falscher Aufruf endet mit 2`() {
        assertEquals(2, cli("nix").first)
        assertEquals(2, cli("run-state", "--run", "r1", "--step", "discover").first)
        assertEquals(2, cli(*base("--stepp", "x")).first)
        assertEquals(2, cli(*base("--note", "a", "--note", "b")).first)
        assertEquals(2, cli(*base("--note")).first)
        assertEquals(2, cli(*base("--note", "--pr")).first)
    }

    @Test
    fun `ungültige Eingabe endet mit 1 und schreibt nichts`() {
        assertEquals(1, cli("run-state", "--root", root.toString(), "--run", "r1", "--step", "x", "--status", "done").first)
        assertEquals(1, cli(*base("--pr", "javascript:alert(1)")).first)
        assertEquals(1, cli(*base("--note", "a\u0000b")).first)
        assertEquals(1, cli(*base("--note", "x".repeat(501))).first)
        assertEquals(1, cli("run-state", "--root", root.toString(), "--run", "latest", "--step", "discover", "--status", "done").first)
        assertFalse(root.resolve("runs").exists())
    }

    @Test
    fun `agent-input gibt den Auftrag aus, Fehler enden mit 1 bzw 2`() {
        cli(*base())
        root.resolve("runs/r1/auftrag.yaml").writeText("mode: neu")
        val (code, out, _) = cli("agent-input", "--root", "$root", "--run", "r1", "--agent", "bearbeiter")
        assertEquals(0, code)
        assertContains(out, "Lauf-ID: r1")
        val (unknown, _, err) = cli("agent-input", "--root", "$root", "--run", "r1", "--agent", "nix")
        assertEquals(1, unknown)
        assertContains(err, "Unbekannter Agent")
        assertEquals(2, cli("agent-input", "--root", "$root", "--run", "r1").first)
        val (notNumber, _, numberErr) = cli("agent-input", "--root", "$root", "--run", "r1", "--agent", "bearbeiter", "--paket", "zwei")
        assertEquals(1, notNumber)
        assertContains(numberErr, "--paket muss eine Zahl sein")
        val text = root.resolve("runs/r1/text/s").also { it.createDirectories() }
        root.resolve("runs/r1/auftrag.yaml").writeText("{mode: neu, keywords: [Pairing]}")
        text.resolve("toc.yaml").writeText(
            "sections:\n" + (1..17).joinToString("\n") { "  - {number: \"$it\", title: Pairing, chars: 1, file: $it.txt}" },
        )
        text.resolve("requirements.yaml").writeText("requirements: []")
        val (ok, second, _) = cli("agent-input", "--root", "$root", "--run", "r1", "--agent", "extractor", "--paket", "2")
        assertEquals(0, ok)
        assertContains(second, "Paket: 2 von 2")
        val (missing, _, missingErr) = cli("agent-input", "--root", "$root", "--run", "r1", "--agent", "extractor", "--paket", "3")
        assertEquals(1, missing)
        assertContains(missingErr, "Paket 3 gibt es nicht")
    }

    @Test
    fun `gates und pr-text brechen ohne Lauf mit Exit 1 und Meldung ab`() {
        val (code, _, err) = cli("gates", "--root", "$root", "--run", "fehlt")
        assertEquals(1, code)
        assertContains(err, "Lauf fehlt")
        val (code2, _, err2) = cli("pr-text", "--root", "$root", "--run", "fehlt")
        assertEquals(1, code2)
        assertContains(err2, "proposal.md fehlt")
        assertEquals(2, cli("gates", "--root", "$root").first, "--run ist Pflicht")
    }

    @Test
    fun `gates meldet rote Gates als Fehler mit Namen, grüne mit dem Pfad der Datei`() {
        assertEquals("Gates grün: runs/r1/abnahme/gates.txt", gatesOutcome("r1", emptyList()))
        val message = assertThrows<IllegalArgumentException> { gatesOutcome("r1", listOf("check", "validate")) }.message!!
        assertContains(message, "gates: rot: check; validate")
        assertContains(message, "runs/r1/abnahme/gates.txt")
    }

    @Test
    fun `pr-text schreibt die Datei und nennt den Pfad`() {
        root.resolve("runs/r1").createDirectories()
        root.resolve("review").createDirectories()
        root.resolve("runs/r1/proposal.md").writeText("## Fakten\n\nx\n")
        root.resolve("runs/r1/pr-body.md").writeText("## Fakten\n\nx\n\n---\n\n## Prüfbericht\n\nBericht\n")
        root.resolve("runs/r1/state.json").writeText("""{"pr": "https://github.com/o/r/pull/5"}""")
        root.resolve("review/5.yaml").writeText("pr: 5\nbefunde: []\n")
        root.resolve("runs/r1/review-answer.yaml").writeText("checkliste:\n  - {eintrag: a, antworten: {1: ok}}\nbefunde: []\n")
        val (code, out, _) = cli("pr-text", "--root", "$root", "--run", "r1")
        assertEquals(0, code)
        assertContains(out, "abnahme/pr-text.md")
        val text = root.resolve("runs/r1/abnahme/pr-text.md").readText()
        assertContains(text, "- belege: ok 1, befund 0, nicht betroffen 0")
        assertContains(text, "Keine Befunde.")
    }

    @Test
    fun `parseOptions Randfälle, der erste Fehler gewinnt`() {
        val known = listOf("run", "note")

        fun msg(vararg a: String) = parseOptions(a.toList(), known).exceptionOrNull()!!.message!!
        assertEquals(emptyMap(), parseOptions(emptyList(), known).getOrThrow())
        assertEquals(mapOf("note" to ""), parseOptions(listOf("--note", ""), known).getOrThrow(), "ein leerer Wert ist erlaubt")
        assertEquals(mapOf("run" to "r1", "note" to "a"), parseOptions(listOf("--run", "r1", "--note", "a"), known).getOrThrow())
        assertContains(msg("foo"), "Unerwartetes Argument 'foo'")
        assertContains(msg("--note", "Ein", "Satz", "--run", "r1"), "Unerwartetes Argument 'Satz' nach '--note Ein'")
        assertContains(msg("--note", "A", "B", "C"), "Unerwartetes Argument 'B' nach '--note A'")
        assertContains(msg("--run"), "Option ohne Wert: --run")
        assertContains(msg("--note", "--"), "Wert fehlt für --note")
        assertContains(msg("--note", "--x"), "Wert fehlt für --note")
        assertContains(msg("--run", "a", "--run", "b"), "Option doppelt: --run")
        assertContains(msg("--zzz", "a"), "Unbekannte Option: --zzz")
        assertContains(msg("foo", "--zzz"), "Unerwartetes Argument 'foo'")
    }

    @Test
    fun `ein zerlegter Wert mit Leerzeichen wird benannt, nicht als fehlende Option gemeldet`() {
        val (code, _, err) = cli("run-state", "--run", "r1", "--step", "discover", "--status", "done", "--note", "Ein", "Satz")
        assertEquals(2, code)
        assertContains(err, "Unerwartetes Argument 'Satz'")
        assertContains(err, "einfache Anführungszeichen")
        assertFalse("--step fehlt" in err)
        val (code2, _, err2) = cli("run-state", "--run", "r1", "--step", "discover", "--status", "done", "--note")
        assertEquals(2, code2)
        assertContains(err2, "Option ohne Wert: --note")
    }

    @Test
    fun `preflight endet bei Abweichung mit 1, bei falschem Aufruf mit 2`() {
        val (code, _, err) = cli("preflight", "--root", "${root.resolve("fehlt")}", "--session", "$root")
        assertEquals(1, code)
        assertContains(err, "preflight:")
        assertEquals(2, cli("preflight", "--stand", "x").first)
    }

    @Test
    fun `discover warnt bei nicht aufgelöster Version und endet mit 0`() {
        root.resolve("runs/r1").createDirectories()
        root.resolve("runs/r1/auftrag.yaml").writeText("mode: neu\nsourceHints: [gemSpec_KT]\n")
        root.resolve("rules").createDirectories()
        root.resolve("rules/discover.yaml").writeText(
            "entryPages:\n  - {url: \"https://gemspec.gematik.de/docs/gemSpec/\", art: spezifikation}\n",
        )
        val site = root.resolve("fixtures/gemspec.gematik.de/docs/gemSpec").also { it.createDirectories() }
        site.resolve("index.html").writeText("""<a href="/docs/gemSpec/gemSpec_KT/">gemSpec_KT</a>""")
        val (code, out, _) = cli("discover", "--root", "$root", "--run", "r1", "--fixtures", "${root.resolve("fixtures")}")
        assertEquals(0, code)
        assertContains(
            out,
            "Warnung: Version nicht aufgelöst: gemSpec_KT (https://gemspec.gematik.de/docs/gemSpec/gemSpec_KT/): HTTP 404",
        )
    }

    /** Ausgabe von `discover` für [docs] Dokumente, die alle das Stichwort `gemSpec_D` treffen und keine Dokumentseite haben. */
    private fun discoverOut(docs: Int): String {
        root.resolve("runs/r1").createDirectories()
        root.resolve("runs/r1/auftrag.yaml").writeText("mode: neu\nsourceHints: [gemSpec_D]\n")
        root.resolve("rules").createDirectories()
        root.resolve("rules/discover.yaml").writeText(
            "entryPages:\n  - {url: \"https://gemspec.gematik.de/docs/gemSpec/\", art: spezifikation}\n",
        )
        val site = root.resolve("fixtures/gemspec.gematik.de/docs/gemSpec").also { it.createDirectories() }
        site.resolve("index.html").writeText((1..docs).joinToString("") { """<a href="/docs/gemSpec/gemSpec_D$it/">gemSpec_D$it</a>""" })
        val (code, out, _) = cli("discover", "--root", "$root", "--run", "r1", "--fixtures", "${root.resolve("fixtures")}")
        assertEquals(0, code)
        return out
    }

    private fun String.unresolved() = lines().filter { it.startsWith("Warnung: Version nicht aufgelöst:") }

    @Test
    fun `discover zeigt bis zu fünf nicht aufgelöste Versionen einzeln und zählt den Rest`() {
        discoverOut(5).unresolved().also {
            assertEquals(5, it.size)
            assertTrue(it.none { l -> "weitere" in l })
        }
        root.resolve("runs/r1").toFile().deleteRecursively()
        discoverOut(6).unresolved().also {
            assertEquals(6, it.size)
            assertEquals("Warnung: Version nicht aufgelöst: 1 weitere", it.last())
        }
        root.resolve("runs/r1").toFile().deleteRecursively()
        assertEquals("Warnung: Version nicht aufgelöst: 2 weitere", discoverOut(7).unresolved().last())
    }

    @Test
    fun `discover warnt bei einem Stichwort, das mehr als die Hälfte des Katalogs trifft`() {
        assertContains(discoverOut(12), "Warnung: Stichwort grenzt nicht ein: 'gemspec_d' trifft 12 von 12 Einträgen")
        root.resolve("runs/r1").toFile().deleteRecursively()
        assertFalse("grenzt nicht ein" in discoverOut(9), "unter 10 Einträgen keine Warnung")
    }

    @Test
    fun `discover meldet in spec und korrektur übersprungen und endet mit 0`() {
        root.resolve("runs/r1").createDirectories()
        listOf("spec", "korrektur").forEach { mode ->
            root.resolve("runs/r1/auftrag.yaml").writeText("mode: $mode\nsourceHints: [gemSpec_KT]\n")
            val (code, out, _) = cli("discover", "--root", "$root", "--run", "r1")
            assertEquals(0, code, mode)
            assertContains(out, "übersprungen")
            assertFalse(out.contains("Warnung"), mode)
            assertFalse(root.resolve("runs/r1/catalog.yaml").exists(), mode)
        }
    }

    @Test
    fun `fetch ohne betroffene Quelle ruft nichts ab und schreibt kein sources yaml`() {
        copyFixtureData(root)
        root.resolve("runs/r1").createDirectories()
        root.resolve("runs/r1/auftrag.yaml").writeText(
            "mode: spec\narea: x\nkeywords: [zzz1, zzz2, zzz3]\nsourceHints: [gemSpec_Gibtsnicht]\n",
        )

        val (code, out, _) = cli("fetch", "--root", "$root", "--run", "r1")

        assertEquals(0, code)
        assertEquals("0 Quellen (0 neu), 0 Einträge", out.lines().first())
        assertTrue(root.resolve("runs/r1/scope.yaml").exists())
        assertFalse(root.resolve("runs/r1/sources.yaml").exists())
    }

    @Test
    fun `fetch mit betroffener Quelle nennt Kopfzeile und je Quelle den Status`() {
        copyFixtureData(root)
        root.resolve("runs/r1").createDirectories()
        root.resolve("runs/r1/auftrag.yaml").writeText(
            "mode: spec\narea: x\nkeywords: [gemSpec_Beispiel]\nsourceHints: [gemSpec_Beispiel]\n",
        )
        val fixtures = root.resolve("fixtures").also { it.createDirectories() }

        val (code, out, _) = cli("fetch", "--root", "$root", "--run", "r1", "--fixtures", "$fixtures")

        assertEquals(0, code)
        assertContains(out, "1 Quellen (0 neu)")
        assertContains(out, "gemSpec_Beispiel: unklar")
        assertTrue(root.resolve("runs/r1/sources.yaml").exists())
    }

    @Test
    fun `der Einzelbefehl sources-check ist entfallen, scope bleibt`() {
        assertEquals(2, cli("sources-check", "--root", "$root", "--run", "r1").first)
        copyFixtureData(root)
        root.resolve("runs/r1").createDirectories()
        root.resolve("runs/r1/auftrag.yaml").writeText(
            "mode: spec\narea: x\nkeywords: [zzz1, zzz2, zzz3]\nsourceHints: [gemSpec_Gibtsnicht]\n",
        )
        assertEquals(0, cli("scope", "--root", "$root", "--run", "r1").first)
    }

    @Test
    fun `defekte state json endet mit 3`() {
        root.resolve("runs/r1").createDirectories()
        root.resolve("runs/r1/state.json").writeText("{\"runId\":")
        val (code, _, err) = cli(*base())
        assertEquals(3, code)
        assertContains(err, "state.json")
    }

    @Test
    fun `review-init verlangt eine positive Zahl und die Befundliste`() {
        for (pr in listOf("abc", "0", "-5", "2147483648", "1.5", "")) {
            val (code, _, err) = cli("review-init", "--root", "$root", "--pr", pr)
            assertEquals(1, code, pr)
            assertTrue("positive Zahl" in err, "$pr: $err")
        }
        val (code, _, err) = cli("review-init", "--root", "$root", "--pr", "1")
        assertEquals(1, code)
        assertContains(err, "review/1.yaml gibt es nicht")
    }

    @Test
    fun `review-init legt Kopie und Commit an und überschreibt beim zweiten Aufruf nichts`() {
        root.resolve("review").createDirectories()
        root.resolve("review/5.yaml").writeText("pr: 5\ntyp: code\nbefunde: []\n")
        listOf(
            listOf("init", "-q"),
            listOf("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "--allow-empty", "-m", "x"),
        ).forEach {
            assertEquals(0, ProcessBuilder(listOf("git") + it).directory(root.toFile()).start().waitFor())
        }

        val (ok, out, _) = cli("review-init", "--root", "$root", "--pr", "5")

        assertEquals(0, ok)
        assertContains(out, "review-stand.yaml")
        assertTrue(root.resolve("runs/review-5/review-commit.txt").readText().matches(Regex("[0-9a-f]{40}\\n")))
        assertEquals(root.resolve("review/5.yaml").readText(), root.resolve("runs/review-5/review-stand.yaml").readText())
        val (again, _, err) = cli("review-init", "--root", "$root", "--pr", "5")
        assertEquals(1, again)
        assertContains(err, "nicht überschreiben")
    }

    @Test
    fun `check step review und review-list melden Fehler mit 1 und schreiben bei Erfolg die Liste`() {
        val rd = root.resolve("runs/r1").also { it.createDirectories() }
        val entry = root.resolve("data/a.yaml").also { it.parent.createDirectories() }.also { it.writeText("id: a\n") }
        rd
            .resolve(
                "state.json",
            ).writeText("{\"runId\":\"r1\",\"steps\":[],\"status\":\"running\",\"pr\":\"https://github.com/o/r/pull/4\"}")
        rd.resolve("review-input.yaml").writeText(
            "pr: 4\nart: korrektur\nchanged: [data/a.yaml]\n" +
                "maschinell: [{eintrag: data/a.yaml, antworten: {\"11\": nicht betroffen, \"12\": ok}, befunde: []}]\n",
        )
        rd.resolve("review-answer.yaml").writeText("checkliste: []\nbefunde: []\n")
        val (bad, _, err) = cli("check", "--root", "$root", "--run", "r1", "--step", "review")
        assertEquals(1, bad)
        assertContains(err, "checkliste ohne data/a.yaml")
        assertEquals(1, cli("review-list", "--root", "$root", "--run", "r1").first)
        assertFalse(root.resolve("review").exists())
        val rows = (1..14).joinToString(", ") { "$it: ok" }
        rd
            .resolve(
                "review-answer.yaml",
            ).writeText("checkliste:\n  - eintrag: ${root.relativize(entry)}\n    antworten: {$rows}\nbefunde: []\n")
        assertEquals(0, cli("check", "--root", "$root", "--run", "r1", "--step", "review").first)
        // `review-list` merkt sich den geprüften Commit: dafür braucht es ein echtes Repo mit einem Commit.
        listOf(
            listOf("init", "-q"),
            listOf("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "--allow-empty", "-m", "x"),
        ).forEach {
            assertEquals(0, ProcessBuilder(listOf("git") + it).directory(root.toFile()).start().waitFor())
        }
        val (ok, out, _) = cli("review-list", "--root", "$root", "--run", "r1")
        assertEquals(0, ok)
        assertContains(out, "0 Befunde")
        assertTrue(root.resolve("review/4.yaml").exists())
        assertTrue(rd.resolve("review-commit.txt").readText().matches(Regex("[0-9a-f]{40}\\n")))
        // `agent-input --agent abnahme` braucht danach nur noch PR-Text und Gate-Ergebnisse der Hauptsitzung.
        val head =
            ProcessBuilder(
                "git",
                "rev-parse",
                "HEAD",
            ).directory(root.toFile()).start().inputStream.readBytes().decodeToString().trim()
        assertEquals(0, ProcessBuilder("git", "update-ref", "refs/remotes/origin/main", head).directory(root.toFile()).start().waitFor())
        val args = arrayOf("agent-input", "--root", "$root", "--run", "r1", "--agent", "abnahme")
        val (noGates, _, missing) = cli(*args)
        assertEquals(1, noGates)
        assertContains(missing, "pr-text.md fehlt in")
        rd.resolve("abnahme").createDirectories()
        rd.resolve("abnahme/pr-text.md").writeText("Text\n")
        rd.resolve("abnahme/gates.txt").writeText("Stand $head\n")
        val (abnahme, abnahmeOut, _) = cli(*args)
        assertEquals(0, abnahme)
        assertContains(abnahmeOut, "Gesamter Diff: ${rd.toAbsolutePath()}/abnahme/full.diff")
        assertTrue(rd.resolve("abnahme/full.diff").exists())
        // `--base --x` scheitert schon beim Lesen der Optionen (Exit 2); ein Bereich erreicht die Prüfung des Refs.
        val (badBase, _, badErr) = cli(*args, "--base", "a..b")
        assertEquals(1, badBase)
        assertContains(badErr, "--base ist kein einfacher Git-Ref")
    }

    @Test
    fun `draft-facts schreibt den Fakt, nennt Übersprungene und scheitert ohne fact-ids yaml mit 1`() {
        val rd = root.resolve("runs/r1").also { it.createDirectories() }
        rd.resolve("auftrag.yaml").writeText("mode: neu\narea: Test\nkeywords: [a, b, c]\n")
        rd.resolve("candidates.yaml").writeText(
            "- {id: K-1, source: gemSpec_KT, section: \"1.1\", quote: alpha, statement: \"Ein Terminal tut alpha.\"}\n" +
                "- {id: K-2, source: gemSpec_KT, section: \"1.2\", quote: beta, statement: \"Ein Terminal tut beta.\"}\n",
        )
        rd.resolve("verified.yaml").writeText(
            "- {candidate: K-1, verdict: belegt, reason: R., locator: {section: \"1.1\"}}\n" +
                "- {candidate: K-2, verdict: belegt, reason: R., locator: {section: \"1.2\"}}\n",
        )
        val args = arrayOf("draft-facts", "--root", root.toString(), "--run", "r1", "--date", "2026-12-13")
        val (missing, _, missingErr) = cli(*args)
        assertEquals(1, missing)
        assertContains(missingErr, "fact-ids.yaml fehlt")
        rd.resolve("fact-ids.yaml").writeText(
            "prefixes: {gemSpec_KT: KT}\nproposedPrefixes: {}\nids:\n" +
                "  - {candidate: K-1, id: F-KT-001, source: gemSpec_KT, change: neu}\n" +
                "  - {candidate: K-2, id: F-KT-002, source: gemSpec_KT, change: abweichend}\n",
        )
        val (code, out, _) = cli(*args)
        assertEquals(0, code)
        assertContains(out, "F-KT-001: geschrieben")
        assertContains(out, "K-2 (F-KT-002): abweichend")
        assertContains(root.resolve("data/facts/gemSpec_KT.yaml").readText(), "lastChange: {type: neu, date: 2026-12-13}")
        // Eine Wiederholung ohne --date (Standard: heute) schreibt nichts neu und meldet den Fakt wieder als geschrieben.
        val (again, againOut, _) = cli("draft-facts", "--root", root.toString(), "--run", "r1")
        assertEquals(0, again)
        assertContains(againOut, "F-KT-001: geschrieben")
        val (badDate, _, badErr) = cli("draft-facts", "--root", root.toString(), "--run", "r1", "--date", "13.12.2026")
        assertEquals(1, badDate)
        assertContains(badErr, "--date: JJJJ-MM-TT erwartet")
        assertEquals(2, cli("draft-facts", "--root", root.toString()).first)
    }
}
