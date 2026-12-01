package de.tiregelwerk.build

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Versionslogik aus `.github/scripts/release-version.sh`, die `publish.yml` aufruft (Issue 43). */
class ReleaseVersionScriptTest {
    private val script = Path.of("../../.github/scripts/release-version.sh").toAbsolutePath().normalize()

    private data class Result(
        val exit: Int,
        val out: String,
        val err: String,
    )

    private fun plan(
        week: String,
        published: List<String> = emptyList(),
        tags: List<String> = emptyList(),
        version: String? = null,
    ): Result {
        val dir = Files.createTempDirectory("release")
        val p = dir.resolve("published").also { it.writeText(published.joinToString("\n")) }
        val t = dir.resolve("tags").also { it.writeText(tags.joinToString("\n")) }
        val cmd = listOfNotNull("bash", script.toString(), week, p.toString(), t.toString(), version)
        val proc = ProcessBuilder(cmd).start()
        val out =
            proc.inputStream
                .bufferedReader()
                .readText()
                .trim()
        val err =
            proc.errorStream
                .bufferedReader()
                .readText()
                .trim()
        return Result(proc.waitFor(), out, err)
    }

    private fun assertRejected(
        r: Result,
        reason: String,
    ) {
        assertEquals(1, r.exit, r.out)
        assertTrue(r.err.contains(reason), r.err)
    }

    @Test
    fun `first release of a week starts at N 0, also without any published version`() {
        assertEquals(Result(0, "2026.49.0", ""), plan("2026.49", published = listOf("2026.12.0")))
        assertEquals(Result(0, "2026.49.0", ""), plan("2026.49"))
    }

    @Test
    fun `further release of a week counts up from the highest N over published versions and tags`() {
        assertEquals("2026.49.3", plan("2026.49", published = listOf("2026.49.0", "2026.49.2", "2026.48.7")).out)
        assertEquals("2026.49.2", plan("2026.49", published = listOf("2026.49.0"), tags = listOf("2026.49.1")).out)
    }

    @Test
    fun `week 12 of the old month format counts as an earlier version`() {
        assertEquals("2026.49.0", plan("2026.49", published = listOf("2026.12.0"), tags = listOf("2026.12.0")).out)
    }

    @Test
    fun `given version from a tag is accepted when new, in format and not in the future`() {
        assertEquals("2026.49.1", plan("2026.49", published = listOf("2026.49.0"), version = "2026.49.1").out)
        assertEquals("2026.53.0", plan("2026.53", published = listOf("2026.52.0"), version = "2026.53.0").out)
    }

    @Test
    fun `rejects wrong format, week 00 and 54, leading zero and three-digit N`() {
        listOf("2026.12", "2026.00.0", "2026.54.0", "2026.9.0", "2026.49.01", "2026.49.100", "v2026.49.0").forEach {
            assertRejected(plan("2026.53", version = it), "hat nicht das Format JJJJ.KW.N")
        }
    }

    @Test
    fun `rejects an already published version`() =
        assertRejected(plan("2026.49", published = listOf("2026.49.1"), version = "2026.49.1"), "schon veröffentlicht")

    @Test
    fun `rejects a version older than the latest published one`() =
        assertRejected(
            plan("2026.50", published = listOf("2026.50.0"), version = "2026.49.1"),
            "nicht neuer als die veröffentlichte 2026.50.0",
        )

    @Test
    fun `rejects a version after the current week, also across the year`() {
        assertRejected(plan("2026.49", version = "2026.50.0"), "liegt nach der aktuellen Woche 2026.49")
        assertRejected(plan("2026.53", version = "2027.01.0"), "liegt nach der aktuellen Woche 2026.53")
    }
}
