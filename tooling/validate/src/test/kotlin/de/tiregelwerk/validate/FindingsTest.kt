package de.tiregelwerk.validate

import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.relativeTo
import kotlin.io.path.walk
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FindingsTest {
    private val fixtures = Path.of("../model/src/test/resources/fixtures").toAbsolutePath().normalize()
    private val schemaDir = Path.of("../../schema").toAbsolutePath().normalize()
    private val today = java.time.LocalDate.parse("2026-12-01")

    /** Ohne `base` ruft `findings` kein `git` auf: Ein Baum ohne Repo und ohne `rules/` liefert nur Validator und Review. */
    @Test
    fun `without base findings needs no git and equals validator plus review`() {
        val dir = Files.createTempDirectory("nogit")
        fixtures.walk().filter { Files.isRegularFile(it) }.forEach {
            val target = dir.resolve(it.relativeTo(fixtures).toString())
            Files.createDirectories(target.parent)
            it.copyTo(target)
        }
        assertEquals(Validator.validate(dir, schemaDir, today) + Review.check(dir), findings(dir, null, schemaDir, today))
    }

    /** Ein unbekannter Git-Stand ist eine Meldung mit Exit 1, kein Stacktrace. */
    @Test
    fun `run reports an unknown base as a line and exits with 1`() {
        val dir = Files.createTempDirectory("nogit")
        val out = ByteArrayOutputStream()
        assertEquals(1, run(arrayOf(dir.toString(), "--base", "gibt-es-nicht"), PrintStream(out)))
        assertTrue("--base: git merge-base" in out.toString(), out.toString())
    }
}
