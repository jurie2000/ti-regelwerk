package de.tiregelwerk.validate

import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.relativeTo
import kotlin.io.path.walk
import kotlin.test.assertEquals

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
}
