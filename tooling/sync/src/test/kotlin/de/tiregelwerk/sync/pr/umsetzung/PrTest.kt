package de.tiregelwerk.sync.pr.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.ProcResult
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.IOException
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

class PrTest {
    private companion object {
        /** Alle festen Überschriften von `proposal.md`, damit `check --step propose` grün ist. */
        val PROPOSAL =
            "# Vorschlag\nEintrag X geändert.\n\n" +
                listOf("Quellen", "Fakten", "Modell-Einträge", "Geprüft, unverändert:", "Geklärt", "Folgelauf").joinToString("") {
                    "## $it\n\nKeine.\n\n"
                } +
                "## Offene Punkte\n\n" + listOf("Entscheidung", "Quelle fehlt", "Datenmodell").joinToString("") { "### $it\n\nKeine.\n\n" }
    }

    @TempDir
    lateinit var tmp: Path

    private val today = LocalDate.parse("2026-12-07")
    private lateinit var repo: Path
    private lateinit var remote: Path

    /** git läuft echt, gh wird aufgezeichnet. */
    private class Fake(
        val labels: String = """[{"name":"bug"}]""",
        val ghMissing: Boolean = false,
        val loggedIn: Boolean = true,
        val openPr: String? = null,
        val failOn: String? = null,
        val createOutput: String = "Creating pull request\nhttps://github.com/x/y/pull/9\n",
    ) : Runner {
        val ghCalls = mutableListOf<List<String>>()
        var bodyAtCreate: String? = null

        override fun run(
            dir: Path,
            cmd: List<String>,
        ): ProcResult {
            if (cmd[0] != "gh") return SystemRunner.run(dir, cmd)
            if (ghMissing) throw IOException("gh: not found")
            ghCalls += cmd
            if (failOn != null && cmd.drop(1).take(2).joinToString(" ") == failOn) return ProcResult(1, "", "boom")
            return when {
                cmd[1] == "auth" -> if (loggedIn) ProcResult(0, "Logged in", "") else ProcResult(1, "", "not logged in")
                cmd[1] == "label" && cmd[2] == "list" -> ProcResult(0, labels, "")
                cmd[1] == "pr" && cmd[2] == "list" ->
                    ProcResult(
                        0,
                        if (openPr ==
                            null
                        ) {
                            "[]"
                        } else {
                            """[{"url":"$openPr"},{"url":"https://github.com/x/y/pull/99"}]"""
                        },
                        "",
                    )
                cmd[1] == "pr" -> {
                    bodyAtCreate = Path.of(cmd[cmd.indexOf("--body-file") + 1]).readText()
                    ProcResult(0, createOutput, "")
                }
                else -> ProcResult(0, "", "")
            }
        }
    }

    private fun git(vararg args: String) =
        SystemRunner
            .run(repo, listOf("git") + args)
            .also { check(it.exit == 0) { it.err } }
            .out
            .trim()

    @BeforeEach
    fun setup() {
        remote = tmp.resolve("remote.git").also { it.createDirectories() }
        SystemRunner.run(remote, listOf("git", "init", "-q", "--bare"))
        repo = tmp.resolve("repo").also { it.createDirectories() }
        git("init", "-q", "-b", "main")
        git("config", "user.email", "t@example.org")
        git("config", "user.name", "Test")
        git("remote", "add", "origin", remote.toString())
        repo
            .resolve("data")
            .createDirectories()
            .resolve("a.yaml")
            .writeText("a: 1\n")
        repo.resolve("README.md").writeText("alt\n")
        git("add", ".")
        git("commit", "-q", "-m", "start")
        val run = repo.resolve("runs/r1").also { it.createDirectories() }
        run.resolve("auftrag.yaml").writeText("mode: spec\narea: Kartenterminal und Konnektor\nkeywords: [Kartenterminal]\n")
        run.resolve("proposal.md").writeText(PROPOSAL)
        run.resolve("candidates.yaml").writeText("candidates: []\n")
        run.resolve("verified.yaml").writeText("[]\n")
        run.resolve("fact-ids.yaml").writeText("prefixes: {}\nproposedPrefixes: {}\nids: []\n")
        repo.resolve("data/a.yaml").writeText("a: 2\n")
        repo.resolve("README.md").writeText("neu, nicht Teil des Laufs\n")
    }

    @Test
    fun `Branch, Commit nur mit data, Push und gh pr create mit Label und Text`() {
        val gh = Fake()
        val r = Pr.run(repo, "r1", gh, today)
        assertEquals("sync/spec-2026-12-07-kartenterminal-und-konnektor", r.branch)
        assertEquals("https://github.com/x/y/pull/9", r.url)
        assertEquals(r.branch, git("rev-parse", "--abbrev-ref", "HEAD"))
        assertEquals(r.commit, git("rev-parse", "HEAD"))
        assertEquals("data/a.yaml", git("show", "--name-only", "--format=", "HEAD"), "README.md bleibt außerhalb des Commits")
        assertEquals("spec: Kartenterminal und Konnektor", git("log", "-1", "--format=%s"))
        assertTrue(git("status", "--porcelain").contains("README.md"))
        assertEquals(r.commit, SystemRunner.run(remote, listOf("git", "rev-parse", r.branch)).out.trim())

        val create = gh.ghCalls.last()
        assertEquals(listOf("gh", "pr", "create"), create.take(3))
        assertEquals("main", create[create.indexOf("--base") + 1])
        assertEquals(r.branch, create[create.indexOf("--head") + 1])
        assertEquals("spec", create[create.indexOf("--label") + 1])
        assertTrue(gh.bodyAtCreate!!.startsWith("# Vorschlag\nEintrag X geändert."))
        assertTrue(gh.ghCalls.any { it.take(3) == listOf("gh", "label", "create") && it[3] == "spec" })
        assertFalse(create.contains("--force"))
    }

    @Test
    fun `der erzeugte Prüfbericht wird an den PR-Text angehängt, vorhandenes Label wird nicht neu angelegt`() {
        val gh = Fake(labels = """[{"name":"spec"}]""")
        Pr.run(repo, "r1", gh, today)
        assertTrue(gh.bodyAtCreate!!.contains("\n\n---\n\n## Prüfbericht\n\n- **Modus:** spec"), gh.bodyAtCreate)
        assertEquals(gh.bodyAtCreate, repo.resolve("runs/r1/pr-body.md").readText())
        assertEquals(
            repo.resolve("runs/r1/pruefbericht.md").readText().trimEnd(),
            gh.bodyAtCreate!!.substringAfter("\n\n---\n\n").trimEnd(),
        )
        assertTrue(gh.ghCalls.none { it.take(3) == listOf("gh", "label", "create") })
    }

    @Test
    fun `ohne gh bleibt der Branch lokal und es gibt einen Hinweis`() {
        val r = Pr.run(repo, "r1", Fake(ghMissing = true), today)
        assertNull(r.url)
        assertTrue(r.note!!.contains("gh nicht verfügbar"), r.note)
        assertTrue(repo.resolve("runs/r1/pr-body.md").readText().startsWith("# Vorschlag"), "PR-Text für den PR von Hand")
        assertEquals(r.branch, git("rev-parse", "--abbrev-ref", "HEAD"))
        assertEquals("", SystemRunner.run(remote, listOf("git", "branch", "--list")).out.trim())
    }

    @Test
    fun `ohne Änderungen in data, mit Index-Inhalt, bei vorhandenem Branch oder ohne proposal wird nichts angelegt`() {
        git("checkout", "--", "data")
        assertThrows<IllegalArgumentException> { Pr.run(repo, "r1", Fake(), today) }
        assertEquals("main", git("rev-parse", "--abbrev-ref", "HEAD"))

        repo.resolve("data/a.yaml").writeText("a: 3\n")
        git("add", "README.md")
        assertThrows<IllegalArgumentException> { Pr.run(repo, "r1", Fake(), today) }
        git("reset", "-q")

        git("branch", "sync/spec-2026-12-07-kartenterminal-und-konnektor")
        assertThrows<IllegalArgumentException> { Pr.run(repo, "r1", Fake(), today) }
        git("branch", "-D", "sync/spec-2026-12-07-kartenterminal-und-konnektor")

        Files.delete(repo.resolve("runs/r1/proposal.md"))
        assertThrows<IllegalArgumentException> { Pr.run(repo, "r1", Fake(), today) }
        assertEquals("main", git("rev-parse", "--abbrev-ref", "HEAD"))
    }

    @Test
    fun `ungültiger Modus, zu langer Text und Lauf-ID werden abgelehnt`() {
        repo.resolve("runs/r1/auftrag.yaml").writeText("mode: egal\n")
        assertThrows<IllegalArgumentException> { Pr.run(repo, "r1", Fake(), today) }
        repo.resolve("runs/r1/auftrag.yaml").writeText("mode: neu\n")
        repo.resolve("runs/r1/proposal.md").writeText("x".repeat(70000))
        assertTrue(assertThrows<IllegalArgumentException> { Pr.run(repo, "r1", Fake(), today) }.message!!.startsWith("PR-Text zu lang"))
        assertThrows<IllegalArgumentException> { Pr.run(repo, "../r1", Fake(), today) }
    }

    @Test
    fun `zu langer Bericht wird nur im PR-Text gekürzt, teilweise belegte Fakten bleiben`() {
        val run = repo.resolve("runs/r1")
        val numbers = 1..400
        val long = "Aussage ".repeat(20).trim()

        fun verdict(n: Int) = if (n == 7) "teilweise" else "belegt"
        run.resolve("candidates.yaml").writeText(
            numbers.joinToString("") { "- {id: K-$it, source: s, section: '1', quote: q, statement: $long $it}\n" },
        )
        run.resolve("verified.yaml").writeText(numbers.joinToString("") { "- {candidate: K-$it, verdict: ${verdict(it)}}\n" })
        run.resolve("fact-ids.yaml").writeText(
            "ids:\n" + numbers.joinToString("") { "- {candidate: K-$it, id: F-S-$it, source: s, change: neu}\n" },
        )
        repo.resolve("data/facts").createDirectories().resolve("s.yaml").writeText(
            numbers.joinToString("") { "- {id: F-S-$it, statement: $long $it, lastChange: {type: spec}}\n" },
        )
        repo.resolve("data/facts/s.yaml").toFile().appendText("- {id: F-S-401, statement: ohne Kandidat}\n")
        val gh = Fake()
        Pr.run(repo, "r1", gh, today)
        val body = gh.bodyAtCreate!!
        assertTrue(body.contains("| F-S-401 | ohne Kandidat | – | – | ohne Beleg |"))
        assertTrue(body.length <= 65000)
        assertTrue(body.contains("Gekürzt: 399 belegte Fakten"))
        assertTrue(body.contains("| F-S-7 |"))
        assertFalse(body.contains("| F-S-8 |"))
        val full = run.resolve("pruefbericht.md").readText()
        assertTrue(full.contains("| F-S-8 |"))
        assertFalse(full.contains("Gekürzt:"))
    }

    @Test
    fun `PR-Text mit genau 65000 Zeichen wird unverändert angenommen, einer mehr nicht`() {
        val proposalFile = repo.resolve("runs/r1/proposal.md")
        val base = PROPOSAL.trimEnd()
        val sep = "\n\n---\n\n".length
        // Der Bericht hängt nicht vom Text von proposal.md ab; seine Länge ergibt sich aus einem Probelauf.
        val report = Report.build(repo, "r1")!!.trimEnd().length
        proposalFile.writeText(base + "x".repeat(65000 - base.length - sep - report))
        val gh = Fake()
        Pr.run(repo, "r1", gh, today)
        assertEquals(65000, gh.bodyAtCreate!!.length)

        git("checkout", "-q", "main")
        git("branch", "-D", "sync/spec-2026-12-07-kartenterminal-und-konnektor")
        repo.resolve("data/a.yaml").writeText("a: 2\n")
        proposalFile.writeText(base + "x".repeat(65001 - base.length - sep - report))
        val e = assertThrows<IllegalArgumentException> { Pr.run(repo, "r1", Fake(), today) }
        assertTrue(e.message!!.startsWith("PR-Text zu lang"), e.message)
        assertEquals("main", git("rev-parse", "--abbrev-ref", "HEAD"), "kein Branch bei zu langem Text")
    }

    @Test
    fun `Grenze 65000 mit kürzbarem Bericht, bei einem Zeichen mehr wird der Bericht gekürzt`() {
        val run = repo.resolve("runs/r1")
        val long = "Aussage ".repeat(20).trim()
        run.resolve("candidates.yaml").writeText("- {id: K-1, source: s, section: '1', quote: q, statement: $long}\n")
        run.resolve("verified.yaml").writeText("- {candidate: K-1, verdict: belegt}\n")
        run.resolve("fact-ids.yaml").writeText("ids:\n- {candidate: K-1, id: F-S-1, source: s, change: neu}\n")
        val fact = "- {id: F-S-1, statement: $long, lastChange: {type: spec}}\n"
        repo
            .resolve("data/facts")
            .createDirectories()
            .resolve("s.yaml")
            .writeText(fact)
        val base = PROPOSAL.trimEnd()
        val sep = "\n\n---\n\n".length
        val report = Report.build(repo, "r1")!!.trimEnd().length
        val proposalFile = run.resolve("proposal.md")

        proposalFile.writeText(base + "x".repeat(65000 - base.length - sep - report))
        val exact = Fake()
        Pr.run(repo, "r1", exact, today)
        assertEquals(65000, exact.bodyAtCreate!!.length)
        assertFalse(exact.bodyAtCreate!!.contains("Gekürzt:"), "genau 65000: nichts gekürzt")

        git("checkout", "-q", "main")
        git("branch", "-D", "sync/spec-2026-12-07-kartenterminal-und-konnektor")
        // Remote-Branch des ersten Laufs entfernen: `branch -D` löscht nur den lokalen. Der zweite Commit hat denselben Baum,
        // Text und Autor und unterscheidet sich nur im Zeitstempel. Ohne Löschen ist der Push nur in derselben Sekunde ein
        // No-op, sonst lehnt das Remote ihn als non-fast-forward ab.
        git("push", "origin", "--delete", "sync/spec-2026-12-07-kartenterminal-und-konnektor")
        repo.resolve("data/a.yaml").writeText("a: 2\n")
        repo
            .resolve("data/facts")
            .createDirectories()
            .resolve("s.yaml")
            .writeText(fact)
        proposalFile.writeText(base + "x".repeat(65001 - base.length - sep - report))
        val over = Fake()
        val second = Pr.run(repo, "r1", over, today)
        assertEquals("https://github.com/x/y/pull/9", second.url, second.note)
        assertTrue(over.bodyAtCreate!!.contains("Gekürzt: 1 belegte Fakten"), "65001: kompakter Bericht im PR-Text")
        assertTrue(over.bodyAtCreate!!.length <= 65000)
        assertTrue(run.resolve("pruefbericht.md").readText().contains("| F-S-1 |"), "Datei bleibt vollständig")
    }

    @Test
    fun `Push scheitert, ohne Absturz bleiben Branch und Commit bleiben, Hinweis nennt den Fehler`() {
        git("remote", "set-url", "origin", tmp.resolve("gibt-es-nicht.git").toString())
        val gh = Fake()
        val r = Pr.run(repo, "r1", gh, today)
        assertNull(r.url)
        assertTrue(gh.ghCalls.none { it[1] == "pr" || it[1] == "label" }, "nach dem Push-Fehler läuft kein gh pr/label mehr")
        assertTrue(r.note!!.contains("bleibt lokal"), r.note)
        assertTrue(r.note!!.contains("git push"), r.note)
        assertTrue(r.note!!.contains("pr --run r1"), r.note)
        assertEquals(r.branch, git("rev-parse", "--abbrev-ref", "HEAD"))
        assertEquals(r.commit, git("rev-parse", "HEAD"))
    }

    @Test
    fun `zweiter Aufruf nach einem Fehler setzt auf dem Branch auf, ohne neuen Commit`() {
        val good = remote.toString()
        git("remote", "set-url", "origin", tmp.resolve("gibt-es-nicht.git").toString())
        val first = Pr.run(repo, "r1", Fake(), today)
        git("remote", "set-url", "origin", good)
        val gh = Fake()
        val second = Pr.run(repo, "r1", gh, today.plusDays(1))
        assertEquals(first.branch, second.branch, "Datum im Namen darf nicht neu berechnet werden")
        assertEquals(first.commit, second.commit)
        assertEquals("https://github.com/x/y/pull/9", second.url)
        val create = gh.ghCalls.last()
        assertEquals("spec: Kartenterminal und Konnektor", create[create.indexOf("--title") + 1])
        assertEquals("spec", create[create.indexOf("--label") + 1])
        assertEquals(repo.resolve("runs/r1/pr-body.md").readText(), gh.bodyAtCreate)
        assertEquals("2", git("rev-list", "--count", "HEAD"), "start + ein Commit des Laufs")
        assertEquals(first.commit, SystemRunner.run(remote, listOf("git", "rev-parse", first.branch)).out.trim())
    }

    @Test
    fun `gibt es zum Branch schon einen offenen PR, wird er zurückgegeben statt einen zweiten anzulegen`() {
        val gh = Fake(openPr = "https://github.com/x/y/pull/5")
        val r = Pr.run(repo, "r1", gh, today)
        assertEquals("https://github.com/x/y/pull/5", r.url, "bei mehreren Treffern der erste")
        assertTrue(gh.ghCalls.none { it.take(3) == listOf("gh", "pr", "create") || it.take(3) == listOf("gh", "label", "create") })
        assertTrue(gh.ghCalls.first().containsAll(listOf("auth", "--hostname", "github.com")), "Anmeldung nur für github.com")
    }

    @Test
    fun `gh nicht angemeldet, nichts wird gepusht, Branch bleibt lokal`() {
        val r = Pr.run(repo, "r1", Fake(loggedIn = false), today)
        assertNull(r.url)
        assertTrue(r.note!!.contains("nicht angemeldet"), r.note)
        assertEquals("", SystemRunner.run(remote, listOf("git", "branch", "--list")).out.trim())
    }

    @Test
    fun `proposal md ohne die festen Überschriften bricht ab, ohne Branch`() {
        repo.resolve("runs/r1/proposal.md").writeText("# Vorschlag\n\n## Quellen\n\nKeine.\n")
        val e = assertThrows<IllegalArgumentException> { Pr.run(repo, "r1", Fake(), today) }
        assertTrue(e.message!!.contains("Überschriften"), e.message)
        assertEquals("main", git("rev-parse", "--abbrev-ref", "HEAD"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["label list", "label create", "pr list", "pr create"])
    fun `scheitert ein gh-Aufruf nach dem Push, gibt es einen Hinweis statt einer Ausnahme`(failOn: String) {
        val r = Pr.run(repo, "r1", Fake(failOn = failOn), today)
        assertNull(r.url)
        assertTrue(r.note!!.contains("gh $failOn fehlgeschlagen: boom"), r.note)
        assertTrue(r.note!!.contains("ist gepusht"), r.note)
        assertEquals(r.commit, SystemRunner.run(remote, listOf("git", "rev-parse", r.branch)).out.trim())
    }

    @Test
    fun `gh pr create ohne URL in der Ausgabe ergibt einen Hinweis`() {
        val r = Pr.run(repo, "r1", Fake(createOutput = "\n"), today)
        assertNull(r.url)
        assertTrue(r.note!!.contains("keine URL"), r.note)
    }

    private fun failFirstRun() {
        val good = remote.toString()
        git("remote", "set-url", "origin", tmp.resolve("gibt-es-nicht.git").toString())
        Pr.run(repo, "r1", Fake(), today)
        git("remote", "set-url", "origin", good)
    }

    @Test
    fun `Wiederaufnahme bricht ab, wenn data seit dem Commit wieder Änderungen hat`() {
        failFirstRun()
        repo.resolve("data/a.yaml").writeText("a: 9\n")
        assertThrows<IllegalArgumentException> { Pr.run(repo, "r1", Fake(), today) }
        assertEquals("", SystemRunner.run(remote, listOf("git", "branch", "--list")).out.trim(), "nichts gepusht")
    }

    @Test
    fun `Wiederaufnahme nur auf dem Branch des Modus und des Laufs`() {
        failFirstRun()
        repo.resolve("runs/r1/auftrag.yaml").writeText("mode: korrektur\narea: Kartenterminal und Konnektor\nkeywords: [a]\n")
        assertThrows<IllegalArgumentException> { Pr.run(repo, "r1", Fake(), today) }
        repo.resolve("runs/r1/auftrag.yaml").writeText("mode: spec\narea: Kartenterminal und Konnektor\nkeywords: [a]\n")
        git("commit", "-q", "--amend", "-m", "spec: fremder Commit")
        assertThrows<IllegalArgumentException> { Pr.run(repo, "r1", Fake(), today) }
        assertEquals("", SystemRunner.run(remote, listOf("git", "branch", "--list")).out.trim(), "nichts gepusht")
    }

    @Test
    fun `Wiederaufnahme ohne pr-body md oder von main aus setzt nicht auf`() {
        failFirstRun()
        val body = repo.resolve("runs/r1/pr-body.md")
        val text = body.readText()
        Files.delete(body)
        assertThrows<IllegalArgumentException> { Pr.run(repo, "r1", Fake(), today) }
        body.writeText(text)
        git("checkout", "-q", "main")
        assertThrows<IllegalArgumentException> { Pr.run(repo, "r1", Fake(), today) }
    }

    @Test
    fun `Wiederaufnahme mit geändertem proposal md bricht mit Hinweis ab, statt den alten Text zu veröffentlichen`() {
        failFirstRun()
        repo.resolve("runs/r1/proposal.md").writeText(PROPOSAL.replace("Eintrag X geändert.", "Eintrag Y geändert."))
        val e = assertThrows<IllegalArgumentException> { Pr.run(repo, "r1", Fake(), today) }
        assertTrue(e.message!!.contains("weicht von runs/r1/pr-body.md ab"), e.message)
    }

    @Test
    fun `fehlt fact-ids yaml, bricht das Gate ab und legt nichts an`() {
        Files.delete(repo.resolve("runs/r1/fact-ids.yaml"))
        assertThrows<IOException> { Pr.run(repo, "r1", Fake(), today) }
        assertEquals("main", git("rev-parse", "--abbrev-ref", "HEAD"))
        assertFalse(Files.exists(repo.resolve("runs/r1/pr-body.md")))
        assertFalse(Files.exists(repo.resolve("runs/r1/pruefbericht.md")))
    }

    @Test
    fun `ohne area dient das erste Stichwort, sonst die Lauf-ID als Kurzname`() {
        repo.resolve("runs/r1/auftrag.yaml").writeText("mode: korrektur\nkeywords: [SICCT-Pairing]\n")
        assertEquals("sync/korrektur-2026-12-07-sicct-pairing", Pr.run(repo, "r1", Fake(), today).branch)
    }

    @Test
    fun `Kurzname ist ein sicheres Kürzel`() {
        assertEquals("aerzte-uebergaenge-ss", Pr.slug("Ärzte & Übergänge – ß"))
        assertEquals("a-b", Pr.slug("../a;b"))
        assertEquals("x", Pr.slug("x\$(rm -rf /)").take(1))
        assertEquals(40, Pr.slug("a".repeat(100)).length)
        assertEquals("", Pr.slug("---"))
    }
}
