package de.tiregelwerk.gates

import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DiffCoverageTest {
    private val diff =
        """
        diff --git a/tooling/x/src/main/kotlin/de/a/A.kt b/tooling/x/src/main/kotlin/de/a/A.kt
        --- a/tooling/x/src/main/kotlin/de/a/A.kt
        +++ b/tooling/x/src/main/kotlin/de/a/A.kt
        @@ -3,0 +4,2 @@ fun a() {
        +    val x = 1
        +    val y = 2
        @@ -10 +12 @@
        -old
        +new
        @@ -20,1 +21,0 @@
        -removed
        diff --git a/tooling/x/src/test/kotlin/de/a/ATest.kt b/tooling/x/src/test/kotlin/de/a/ATest.kt
        +++ b/tooling/x/src/test/kotlin/de/a/ATest.kt
        @@ -1,0 +2,1 @@
        +test
        diff --git a/tooling/x/src/main/kotlin/de/a/Gone.kt b/tooling/x/src/main/kotlin/de/a/Gone.kt
        +++ /dev/null
        @@ -1,1 +0,0 @@
        """.trimIndent()

    private fun report(lines: String): Path {
        val file = Files.createTempFile("report", ".xml")
        file.writeText(
            """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <!DOCTYPE report PUBLIC "-//JACOCO//DTD Report 1.1//EN" "report.dtd">
            <report name="t"><package name="de/a"><sourcefile name="A.kt">$lines</sourcefile></package></report>
            """.trimIndent(),
        )
        return file
    }

    @Test
    fun `changed lines only in main sources`() {
        assertEquals(mapOf("tooling/x/src/main/kotlin/de/a/A.kt" to setOf(4, 5, 12)), DiffCoverage.changedLines(diff))
    }

    @Test
    fun `report lines by package and file, external DTD not loaded`() {
        val cov = DiffCoverage.lineCoverage(report("""<line nr="4" mi="0" ci="3"/><line nr="5" mi="2" ci="0"/>"""))
        assertEquals(mapOf("de/a/A.kt" to mapOf(4 to true, 5 to false)), cov)
    }

    @Test
    fun `only executable changed lines count`() {
        val changed = DiffCoverage.changedLines(diff)
        val r = DiffCoverage.evaluate(changed, mapOf("de/a/A.kt" to mapOf(4 to true, 5 to false, 99 to false)))
        assertEquals(1, r.covered)
        assertEquals(2, r.total)
        assertEquals(mapOf("tooling/x/src/main/kotlin/de/a/A.kt" to listOf(5)), r.missed)
        assertEquals(100.0, DiffCoverage.evaluate(emptyMap(), emptyMap()).percent)
    }

    private fun git(
        dir: Path,
        vararg args: String,
    ) {
        val p =
            ProcessBuilder(listOf("git", "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false") + args)
                .directory(dir.toFile())
                .redirectErrorStream(true)
                .start()
        val text = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0, text)
    }

    /** Repo mit einer Änderung an A.kt (Zeilen 2 und 3) gegen den Zweig `base`. */
    private fun repo(): Path {
        val dir = Files.createTempDirectory("gitrepo")
        val src = dir.resolve("tooling/x/src/main/kotlin/de/a/A.kt")
        Files.createDirectories(src.parent)
        src.writeText("fun a() {\n}\n")
        git(dir, "init", "-q", "-b", "base")
        git(dir, "add", ".")
        git(dir, "commit", "-q", "-m", "base")
        git(dir, "checkout", "-q", "-b", "pr")
        src.writeText("fun a() {\n    val x = 1\n    val y = 2\n}\n")
        git(dir, "commit", "-q", "-am", "pr")
        return dir
    }

    private fun gate(
        repo: Path,
        report: Path,
    ): Pair<Int, String> {
        val out = ByteArrayOutputStream()
        val code = DiffCoverage.run(listOf("--base", "base", "--report", report.toString(), "--min", "80"), PrintStream(out), repo)
        return code to out.toString()
    }

    @Test
    fun `gate is red when changed code lacks tests`() {
        val (code, text) = gate(repo(), report("""<line nr="2" mi="1" ci="0"/><line nr="3" mi="0" ci="1"/>"""))
        assertEquals(1, code, text)
        assertTrue("1/2 Zeilen (50.0 %)" in text, text)
        assertTrue("A.kt Zeilen 2" in text, text)
    }

    @Test
    fun `gate is green when changed code is covered`() {
        val (code, text) = gate(repo(), report("""<line nr="2" mi="0" ci="1"/><line nr="3" mi="0" ci="1"/>"""))
        assertEquals(0, code, text)
    }

    @Test
    fun `missing report is red`() {
        val (code, text) = gate(repo(), Path.of("gibt-es-nicht.xml"))
        assertEquals(1, code)
        assertTrue("Kover-Bericht fehlt" in text)
    }
}
