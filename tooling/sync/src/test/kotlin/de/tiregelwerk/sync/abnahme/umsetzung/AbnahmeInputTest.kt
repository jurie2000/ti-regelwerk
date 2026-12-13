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
import kotlin.test.assertTrue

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
    private fun git(
        failOn: String? = null,
        ancestor: Int = 0,
    ) = Runner { _, cmd ->
        calls += cmd
        when {
            failOn != null && failOn in cmd -> ProcResult(128, "", "fatal: bad revision")
            "rev-parse" in cmd -> ProcResult(0, "$head\n", "")
            "merge-base" in cmd -> ProcResult(ancestor, "", if (ancestor > 1) "fatal: Not a valid commit name" else "")
            // `--no-index` meldet Unterschiede mit Exit 1.
            "--no-index" in cmd -> ProcResult(1, "step4\n", "")
            else -> ProcResult(0, "diff ${cmd[cmd.size - 2]}\n", "")
        }
    }

    private fun ready() {
        put("runs/r1/review-stand.yaml", "pr: 9\ntyp: code\n")
        put("runs/r1/review-commit.txt", "$sha\n")
        put("review/9.yaml", "pr: 9\n")
        put("runs/r1/abnahme/pr-text.md", "Text\n")
        put("runs/r1/abnahme/gates.txt", "Gates grün auf ${head.take(7)}\ncheck: ok\n")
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
        assertEquals("step4\n", out.resolve(AbnahmeInput.STEP4_DIFF).readText())
        assertEquals("diff $sha..HEAD\n", out.resolve(AbnahmeInput.FIX_DIFF).readText())
        assertEquals("diff origin/main...HEAD\n", out.resolve(AbnahmeInput.FULL_DIFF).readText())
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
        val plain = listOf("git", "-c", "core.quotePath=false", "diff", "--no-ext-diff", "--no-textconv", "--no-color")
        val abs = root.toAbsolutePath()
        assertEquals(
            listOf(
                plain + listOf("--no-index", "--", "$abs/runs/r1/review-stand.yaml", "$abs/review/9.yaml"),
                plain + listOf("$sha..HEAD", "--"),
                plain + listOf("origin/main...HEAD", "--"),
            ),
            calls.filter { "diff" in it },
        )
        assertEquals(listOf("git", "merge-base", "--is-ancestor", sha, "HEAD"), calls.single { "merge-base" in it })
    }

    @Test
    fun `die Basis gilt für den gesamten Diff, ein ungültiger Ref erreicht git nicht`() {
        ready()
        run(base = "origin/dev")
        assertEquals("diff origin/dev...HEAD\n", out.resolve(AbnahmeInput.FULL_DIFF).readText())
        calls.clear()
        listOf("--output=x", "a..b", "").forEach { base ->
            val e = assertThrows<IllegalArgumentException> { run(base = base) }
            assertContains(e.message!!, "--base ist kein einfacher Git-Ref")
        }
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `fehlende Dateien des Laufs nennen Datei, Ort und Abhilfe`() {
        ready()
        val stale = "Schritt review bzw. Skill-Schritt 2 zuerst"
        val noCommit = "review-list bzw. review-init --pr <pr> ausführen (die Datei wird nie von Hand angelegt)"
        val session = "erst gates --run r1, dann pr-text --run r1; bei den Hand-Fällen schreibt die Hauptsitzung pr-text.md selbst"
        mapOf(
            "runs/r1/review-stand.yaml" to stale,
            "runs/r1/review-commit.txt" to noCommit,
            "review/9.yaml" to "Befundliste fehlt",
            "runs/r1/abnahme/pr-text.md" to session,
            "runs/r1/abnahme/gates.txt" to session,
        ).forEach { (name, hint) ->
            val saved = root.resolve(name).readText()
            root.resolve(name).toFile().delete()
            val file = root.toAbsolutePath().resolve(name)
            assertEquals("agent-input: ${file.fileName} fehlt in ${file.parent} ($hint)", failure(), name)
            put(name, saved)
        }
        assertFalse(out.resolve(AbnahmeInput.STEP4_DIFF).exists())
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `leerer PR-Text, leere Gate-Ergebnisse und ein veralteter Stand in gates-txt brechen ab`() {
        ready()
        put("runs/r1/abnahme/pr-text.md", " \n")
        assertEquals("agent-input: pr-text.md in ${root.toAbsolutePath()}/runs/r1/abnahme ist leer", failure())
        put("runs/r1/abnahme/pr-text.md", "Text\n")
        put("runs/r1/abnahme/gates.txt", "\n\n")
        assertEquals("agent-input: gates.txt in ${root.toAbsolutePath()}/runs/r1/abnahme ist leer", failure())
        assertEquals(emptyList(), calls.filter { "diff" in it })
        // Der Stand muss in der ersten Zeile stehen, nicht weiter unten und nicht verkürzt.
        listOf("grün\nStand ${head.take(7)}\n", "Stand ${head.take(6)}\n", "\nStand ${head.take(7)}\n").forEach {
            put("runs/r1/abnahme/gates.txt", it)
            assertEquals(
                "agent-input: gates.txt nennt den Stand ${head.take(7)} nicht in der ersten Zeile: nach dem Fix neu schreiben",
                failure(),
            )
        }
        assertEquals(emptyList(), calls.filter { "diff" in it })
        put("runs/r1/abnahme/gates.txt", "Stand $head, alles grün\n")
        run()
        assertTrue(out.resolve(AbnahmeInput.FULL_DIFF).exists())
    }

    @Test
    fun `review-commit muss ein Vorfahre von HEAD sein`() {
        ready()
        val e = failure(git(ancestor = 1))
        assertEquals(
            "agent-input: review-commit.txt: $sha ist kein Vorfahre von HEAD (${head.take(7)}) in ${root.toAbsolutePath()}/runs/r1",
            e,
        )
        assertContains(failure(git(ancestor = 128)), "agent-input: review-commit.txt: git merge-base --is-ancestor")
        assertContains(failure(git(ancestor = 128)), "Not a valid commit name")
        assertFalse(out.resolve(AbnahmeInput.FIX_DIFF).exists())
        assertEquals(emptyList(), calls.filter { "diff" in it })
    }

    @Test
    fun `review-commit muss ein ganzer Hash sein, kein Ref und kein Schalter`() {
        ready()
        listOf("", "main", "--output=x", "abc123", "B".repeat(40), "$sha\n$sha", "b".repeat(41)).forEach {
            put("runs/r1/review-commit.txt", "$it\n")
            assertContains(failure(), "review-commit.txt: kein Commit (40 oder 64 Hexzeichen, eine Zeile)")
        }
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `review-commit darf 64 Hexzeichen haben, Zeilenende und Leerraum drumherum stören nicht`() {
        ready()
        val long = "d".repeat(64)
        listOf("$long\n", "$sha\r\n", "  $sha \n\n", "\t$long").forEach {
            put("runs/r1/review-commit.txt", it)
            run()
            assertContains(calls.last { "diff" in it }.toString(), "origin/main...HEAD")
            assertEquals(it.trim(), calls.single { "merge-base" in it }[3])
            calls.clear()
        }
    }

    @Test
    fun `pr im Review-Stand fehlt oder ist keine Zahl`() {
        ready()
        listOf("typ: code\n", "pr: x\n", "pr: 0\n", "pr: \"9\"\n", "pr: 9.5\n").forEach {
            put("runs/r1/review-stand.yaml", it)
            assertContains(failure(), "review-stand.yaml: pr fehlt oder ist keine Zahl")
        }
    }

    @Test
    fun `kaputtes YAML im Review-Stand oder in der Befundliste nennt die Datei`() {
        ready()
        put("runs/r1/review-stand.yaml", "pr: [9\n")
        assertContains(failure(), "review-stand.yaml: nicht lesbar")
        ready()
        put("review/9.yaml", "pr: [9\n")
        assertContains(failure(), "9.yaml: nicht lesbar")
    }

    @Test
    fun `die Befundliste muss zum pr des Review-Stands gehören`() {
        ready()
        listOf("pr: 10\n", "pr: \"9\"\n", "typ: code\n").forEach {
            put("review/9.yaml", it)
            assertEquals("9.yaml: pr weicht von review-stand.yaml ab (9): falsche Liste?", failure())
        }
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `ein Git-Fehler in irgendeinem Diff schreibt keine Eingabe und meldet den Aufruf`() {
        ready()
        listOf("$sha..HEAD", "origin/main...HEAD").forEach {
            val e = failure(git(failOn = it))
            assertContains(e, "agent-input: git -c core.quotePath=false diff --no-ext-diff --no-textconv --no-color $it -- in")
            assertContains(e, "fehlgeschlagen: fatal: bad revision")
            assertFalse(out.resolve(AbnahmeInput.STEP4_DIFF).exists())
            assertFalse(out.resolve(AbnahmeInput.FIX_DIFF).exists())
            assertFalse(out.resolve(AbnahmeInput.FULL_DIFF).exists())
        }
        assertContains(failure(git(failOn = "rev-parse")), "agent-input: git rev-parse HEAD")
    }

    @Test
    fun `ein zweiter Aufruf nach geänderter Befundliste zeigt den neuen Stand`() {
        ready()
        run()
        put("review/9.yaml", "pr: 9\n# geändert\n")
        run(Runner { _, cmd -> if ("--no-index" in cmd) ProcResult(1, "neu\n", "") else git().run(root, cmd) })
        assertEquals("neu\n", out.resolve(AbnahmeInput.STEP4_DIFF).readText())
    }

    @Test
    fun `scheitert ein Git-Aufruf, bleiben keine Diffs eines früheren Laufs liegen`() {
        ready()
        run()
        listOf(AbnahmeInput.STEP4_DIFF, AbnahmeInput.FIX_DIFF, AbnahmeInput.FULL_DIFF).forEach { assertTrue(out.resolve(it).exists()) }
        failure(git(failOn = "origin/main...HEAD"))
        listOf(AbnahmeInput.STEP4_DIFF, AbnahmeInput.FIX_DIFF, AbnahmeInput.FULL_DIFF).forEach { assertFalse(out.resolve(it).exists(), it) }
    }

    @Test
    fun `fehlt eine Voraussetzung, bleiben die Diffs eines früheren Laufs unberührt`() {
        ready()
        run()
        root.resolve("runs/r1/abnahme/gates.txt").toFile().delete()
        failure()
        assertTrue(out.resolve(AbnahmeInput.FULL_DIFF).exists())
    }
}
