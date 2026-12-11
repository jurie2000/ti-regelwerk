package de.tiregelwerk.sync.abnahme.umsetzung

import de.tiregelwerk.sync.ablauf.umsetzung.Agent
import de.tiregelwerk.sync.ablauf.umsetzung.AgentInput
import de.tiregelwerk.sync.gemeinsam.umsetzung.ProcResult
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** `agent-input --agent abnahme`. */
class AbnahmeInputTest {
    @TempDir
    lateinit var root: Path

    private val sha = "b".repeat(40)
    private val head = "c".repeat(40)
    private val calls = mutableListOf<List<String>>()
    private val out get() = root.resolve("runs/r1/abnahme")

    private fun put(
        name: String,
        text: String,
    ) = root.resolve(name).also { it.parent.createDirectories() }.writeText(text)

    /** Beantwortet `rev-parse` mit [head] und jeden `diff` mit seinem Aufruf, damit der Test sieht, was wohin kommt. */
    private fun git(failOn: String? = null) =
        Runner { _, cmd ->
            calls += cmd
            when {
                failOn != null && failOn in cmd -> ProcResult(128, "", "fatal: bad revision")
                cmd[1] == "rev-parse" -> ProcResult(0, "$head\n", "")
                // `--no-index` meldet Unterschiede mit Exit 1.
                "--no-index" in cmd -> ProcResult(1, "step4\n", "")
                else -> ProcResult(0, "diff ${cmd.last()}\n", "")
            }
        }

    private fun ready() {
        put("runs/r1/review-stand.yaml", "pr: 9\ntyp: code\n")
        put("runs/r1/review-commit.txt", "$sha\n")
        put("review/9.yaml", "pr: 9\n")
        put("runs/r1/abnahme/pr-text.md", "Text\n")
        put("runs/r1/abnahme/gates.txt", "grün\n")
    }

    private fun run(
        runner: Runner = git(),
        base: String? = null,
    ) = AgentInput.run(root, "r1", Agent.ABNAHME, runner = runner, base = base)

    private fun failure(runner: Runner = git()) = assertThrows<IllegalArgumentException> { run(runner) }.message!!

    @Test
    fun `schreibt die drei Diffs und nennt alle Pfade im Auftrag`() {
        ready()
        val prompt = run()
        assertEquals("step4\n", out.resolve("step4.diff").readText())
        assertEquals("diff $sha..HEAD\n", out.resolve("fix.diff").readText())
        assertEquals("diff origin/main...HEAD\n", out.resolve("full.diff").readText())
        val dir = root.toAbsolutePath().resolve("runs/r1")
        assertEquals(
            listOf(
                "Lauf-ID: r1",
                "Worktree: ${root.toAbsolutePath()} (alle Pfade absolut unter diesem Pfad)",
                "PR: 9",
                "Basis: origin/main",
                "Stand: $head",
                "Review-Commit: $sha",
                "PR-Text: $dir/abnahme/pr-text.md",
                "Gate-Ergebnisse: $dir/abnahme/gates.txt",
                "Befundliste: ${root.toAbsolutePath()}/review/9.yaml",
                "Review-Stand: $dir/review-stand.yaml",
                "Vergleich nach Schritt 4: $dir/abnahme/step4.diff",
                "Diff der Fix-Commits: $dir/abnahme/fix.diff",
                "Gesamter Diff: $dir/abnahme/full.diff",
            ),
            prompt.lines(),
        )
        val noIndex = calls.single { "--no-index" in it }
        assertEquals(listOf("--no-ext-diff", "--no-textconv", "--no-index", "--"), noIndex.subList(2, 6))
    }

    @Test
    fun `die Basis gilt für den gesamten Diff, ein ungültiger Ref erreicht git nicht`() {
        ready()
        run(base = "origin/dev")
        assertEquals("diff origin/dev...HEAD\n", out.resolve("full.diff").readText())
        calls.clear()
        listOf("--output=x", "a..b", "").forEach { base ->
            val e = assertThrows<IllegalArgumentException> { run(base = base) }
            assertContains(e.message!!, "--base ist kein einfacher Git-Ref")
        }
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `fehlende Dateien des Laufs nennen Datei und Abhilfe`() {
        ready()
        listOf(
            "runs/r1/review-stand.yaml",
            "runs/r1/review-commit.txt",
            "review/9.yaml",
            "runs/r1/abnahme/pr-text.md",
            "runs/r1/abnahme/gates.txt",
        ).forEach { name ->
            val saved = root.resolve(name).readText()
            root.resolve(name).toFile().delete()
            val file = name.substringAfterLast('/')
            assertContains(failure(), "agent-input: $file fehlt in")
            put(name, saved)
        }
        assertFalse(out.resolve("step4.diff").exists())
    }

    @Test
    fun `review-commit muss ein ganzer Hash sein, kein Ref und kein Schalter`() {
        ready()
        listOf("", "main", "--output=x", "abc123", "B".repeat(40)).forEach {
            put("runs/r1/review-commit.txt", "$it\n")
            assertContains(failure(), "review-commit.txt: kein Commit (40 Hexzeichen)")
        }
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `pr im Review-Stand fehlt oder ist keine Zahl`() {
        ready()
        listOf("typ: code\n", "pr: x\n", "pr: 0\n").forEach {
            put("runs/r1/review-stand.yaml", it)
            assertContains(failure(), "review-stand.yaml: pr fehlt oder ist keine Zahl")
        }
    }

    @Test
    fun `ein Git-Fehler in irgendeinem Diff schreibt keine Eingabe`() {
        ready()
        listOf("$sha..HEAD", "origin/main...HEAD").forEach {
            assertContains(failure(git(failOn = it)), "agent-input: git diff")
            assertFalse(out.resolve("step4.diff").exists())
        }
        assertContains(failure(git(failOn = "rev-parse")), "agent-input: git rev-parse HEAD")
    }
}
