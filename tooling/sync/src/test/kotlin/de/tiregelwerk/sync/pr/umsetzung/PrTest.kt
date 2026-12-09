package de.tiregelwerk.sync.pr.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.ProcResult
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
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
    @TempDir
    lateinit var tmp: Path

    private val today = LocalDate.parse("2026-12-07")
    private lateinit var repo: Path
    private lateinit var remote: Path

    /** git läuft echt, gh wird aufgezeichnet. */
    private class Fake(
        val labels: String = """[{"name":"bug"}]""",
        val ghMissing: Boolean = false,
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
            return when {
                cmd[1] == "--version" -> ProcResult(0, "gh 2.0", "")
                cmd[1] == "label" && cmd[2] == "list" -> ProcResult(0, labels, "")
                cmd[1] == "pr" -> {
                    bodyAtCreate = Path.of(cmd[cmd.indexOf("--body-file") + 1]).readText()
                    ProcResult(0, "Creating pull request\nhttps://github.com/x/y/pull/9\n", "")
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
        run.resolve("proposal.md").writeText("# Vorschlag\nEintrag X geändert.\n")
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
    fun `Prüfbericht wird an den PR-Text angehängt, vorhandenes Label wird nicht neu angelegt`() {
        repo.resolve("runs/r1/pruefbericht.md").writeText("## Prüfbericht\nF-1 belegt\n")
        val gh = Fake(labels = """[{"name":"spec"}]""")
        Pr.run(repo, "r1", gh, today)
        assertTrue(gh.bodyAtCreate!!.contains("Eintrag X geändert.\n\n---\n\n## Prüfbericht\nF-1 belegt"))
        assertTrue(gh.ghCalls.none { it.take(3) == listOf("gh", "label", "create") })
    }

    @Test
    fun `ohne gh bleibt der Branch lokal und es gibt einen Hinweis`() {
        val r = Pr.run(repo, "r1", Fake(ghMissing = true), today)
        assertNull(r.url)
        assertTrue(r.note!!.contains("bleibt lokal"))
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
        assertThrows<IllegalArgumentException> { Pr.run(repo, "r1", Fake(), today) }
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
            numbers.joinToString("") { "- {id: F-S-$it, statement: $long $it}\n" },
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
    fun `zu langer handgeschriebener Bericht bricht ab, ohne Branch anzulegen`() {
        repo.resolve("runs/r1/pruefbericht.md").writeText("x".repeat(65000))
        val e = assertThrows<IllegalArgumentException> { Pr.run(repo, "r1", Fake(), today) }
        assertTrue(e.message!!.startsWith("PR-Text zu lang"))
        assertEquals("main", git("rev-parse", "--abbrev-ref", "HEAD"))
    }

    @Test
    fun `PR-Text mit genau 65000 Zeichen wird unverändert angenommen`() {
        val proposal = "# Vorschlag"
        repo.resolve("runs/r1/proposal.md").writeText(proposal)
        repo.resolve("runs/r1/pruefbericht.md").writeText("x".repeat(65000 - proposal.length - "\n\n---\n\n".length))
        val gh = Fake()
        Pr.run(repo, "r1", gh, today)
        assertEquals(65000, gh.bodyAtCreate!!.length)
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
