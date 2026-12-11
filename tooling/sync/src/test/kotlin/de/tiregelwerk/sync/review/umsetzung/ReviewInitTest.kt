package de.tiregelwerk.sync.review.umsetzung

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

/** `review-init`: Fixpunkt und geprüfter Commit für PRs ohne Pflege-Lauf. */
class ReviewInitTest {
    @TempDir
    lateinit var root: Path

    private val sha = "b".repeat(40)

    private fun git(
        out: String = "$sha\n",
        exit: Int = 0,
    ) = Runner { _, _ -> ProcResult(exit, out, if (exit == 0) "" else "fatal: kein Repo") }

    private fun list(
        pr: Int = 7,
        inFile: Int = pr,
    ) = root.resolve("review/$pr.yaml").also { it.parent.createDirectories() }.writeText("pr: $inFile\ntyp: code\nbefunde: []\n")

    private fun fails(
        pr: Int = 7,
        runner: Runner = git(),
    ) = assertThrows<IllegalArgumentException> { ReviewInit.init(root, pr, runner) }.message!!

    @Test
    fun `legt Kopie und Commit an`() {
        list()

        val r = ReviewInit.init(root, 7, git())

        assertEquals(root.resolve("runs/review-7/review-stand.yaml"), r.copy)
        assertEquals(root.resolve("review/7.yaml").readText(), r.copy.readText())
        assertEquals("$sha\n", r.commit.readText())
    }

    @Test
    fun `ohne Befundliste oder mit falscher PR-Nummer darin legt es nichts an`() {
        assertContains(fails(), "review/7.yaml gibt es nicht")
        list(inFile = 8)
        assertContains(fails(), "hat pr 8, erwartet 7")
        assertFalse(root.resolve("runs/review-7").exists())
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
        assertContains(fails(runner = git(out = "HEAD\n")), "keinen Commit-Hash")
        assertFalse(root.resolve("runs/review-7").exists())
    }
}
