package de.tiregelwerk.sync.review.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.ProcResult
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `review-init`: Fixpunkt und geprüfter Commit für PRs ohne Pflege-Lauf. */
class ReviewInitTest {
    @TempDir
    lateinit var root: Path

    private val sha = "b".repeat(40)
    private val calls = mutableListOf<Pair<Path, List<String>>>()

    /** `status` meldet [dirty], `rev-parse` den Hash [head]; [exit] gilt für `rev-parse`. */
    private fun git(
        head: String = "$sha\n",
        exit: Int = 0,
        dirty: String = "",
    ) = Runner { dir, cmd ->
        calls += dir to cmd
        if ("status" in cmd) {
            ProcResult(0, dirty, "")
        } else {
            ProcResult(exit, head, if (exit == 0) "" else "fatal: kein Repo")
        }
    }

    private fun list(
        yaml: String = "pr: 7\ntyp: code\nbefunde: []\n",
        pr: Int = 7,
    ) = root.resolve("review/$pr.yaml").also { it.parent.createDirectories() }.writeText(yaml)

    private fun fails(
        pr: Int = 7,
        runner: Runner = git(),
    ) = assertThrows<IllegalArgumentException> { ReviewInit.init(root, pr, runner) }.message!!

    @Test
    fun `legt Kopie und Commit an und fragt git im Wurzelverzeichnis`() {
        list()

        val r = ReviewInit.init(root, 7, git())

        assertEquals(root.resolve("runs/review-7/review-stand.yaml"), r.copy)
        assertEquals(root.resolve("review/7.yaml").readText(), r.copy.readText())
        assertEquals("$sha\n", r.commit.readText())
        assertTrue(calls.all { it.first == root })
        assertEquals(listOf("git", "rev-parse", "HEAD"), calls.last().second)
    }

    @Test
    fun `ein 64-stelliger Hash genügt`() {
        list()
        val long = "c".repeat(64)
        assertEquals("$long\n", ReviewInit.init(root, 7, git(head = "$long\n")).commit.readText())
    }

    @Test
    fun `ohne Befundliste oder mit einem Verzeichnis statt der Datei legt es nichts an`() {
        assertContains(fails(), "review/7.yaml gibt es nicht")
        root.resolve("review/7.yaml").createDirectories()
        assertContains(fails(), "review/7.yaml gibt es nicht")
        assertFalse(root.resolve("runs/review-7").exists())
    }

    @Test
    fun `pr in der Befundliste muss genau die ganze Zahl sein`() {
        for (yaml in listOf("befunde: []\n", "pr: abc\n", "pr: \"7\"\n", "pr: 7.5\n", "pr: ~\n", "pr: 8\n", "")) {
            list(yaml)
            assertTrue("review/7.yaml hat pr" in fails(), yaml)
            assertFalse(root.resolve("runs/review-7").exists(), yaml)
        }
    }

    @Test
    fun `kaputtes YAML ist eine klare Meldung`() {
        list("pr: [7\n")
        assertContains(fails(), "kein gültiges YAML")
    }

    @Test
    fun `überschreibt nie, auch nicht eine einzelne vorhandene Datei`() {
        list()
        ReviewInit.init(root, 7, git())
        root.resolve("review/7.yaml").writeText("pr: 7\ntyp: code\nbefunde: [x]\n")
        assertContains(fails(), "gibt es schon: nicht überschreiben")
        root.resolve("runs/review-7/review-stand.yaml").toFile().delete()
        assertContains(fails(), "gibt es schon: nicht überschreiben")
    }

    @Test
    fun `ein Git-Fehler oder ein Wert, der kein Commit-Hash ist, legt nichts an`() {
        list()
        assertContains(fails(runner = git(exit = 128)), "git rev-parse HEAD")
        assertContains(fails(runner = git(head = "HEAD\n")), "keinen Commit-Hash")
        assertFalse(root.resolve("runs/review-7").exists())
    }

    @Test
    fun `uncommittete Änderungen an versionierten Dateien lehnt es ab`() {
        list()
        assertContains(fails(runner = git(dirty = " M data/a.yaml\n")), "uncommittete Änderungen")
        assertFalse(root.resolve("runs/review-7").exists())
    }

    @Test
    fun `scheitert die Kopie nach dem Commit, bleibt keine einzelne Datei zurück und ein neuer Aufruf geht`() {
        list()
        // Die Befundliste verschwindet, während `git rev-parse` läuft: der Commit ist geschrieben, die Kopie scheitert.
        val vanishing =
            Runner { _, cmd ->
                if ("rev-parse" in cmd) root.resolve("review/7.yaml").toFile().delete()
                ProcResult(0, if ("status" in cmd) "" else "$sha\n", "")
            }
        assertThrows<IOException> { ReviewInit.init(root, 7, vanishing) }
        assertFalse(root.resolve("runs/review-7/review-commit.txt").exists())
        assertFalse(root.resolve("runs/review-7/review-stand.yaml").exists())

        list()
        val r = ReviewInit.init(root, 7, git())

        assertTrue(r.copy.exists() && r.commit.exists())
    }

    @Test
    fun `scheitert das Anlegen mit einem IOException, bleibt keine Commit-Datei zurück`() {
        list()
        // `runs` als Datei: createDirectories scheitert.
        root.resolve("runs").writeText("x")
        assertThrows<IOException> { ReviewInit.init(root, 7, git()) }
        assertFalse(root.resolve("runs/review-7/review-commit.txt").exists())
    }
}
