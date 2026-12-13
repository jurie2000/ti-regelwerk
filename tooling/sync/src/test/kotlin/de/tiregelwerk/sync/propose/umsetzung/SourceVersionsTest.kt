package de.tiregelwerk.sync.propose.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `SourceVersions`: die gemeinsame Sicht von `draft-facts` und `check --step propose` auf `sources.yaml` und `scope.yaml`. */
class SourceVersionsTest {
    @TempDir
    lateinit var dir: Path

    private fun sources(vararg entries: String) = RunFiles.yaml.readTree("sources:\n" + entries.joinToString("") { "  - $it\n" })

    @Test
    fun `gleiche Version, auch mit Rand-Leerraum, und alle Fälle, die nicht gleich sind`() {
        assertTrue(SourceVersions.same(sources("{id: a, oldVersion: \" 1.0 \", newVersion: \"1.0\"}"), "a"))
        assertFalse(SourceVersions.same(sources("{id: a, oldVersion: 1.0, newVersion: 2.0}"), "a"))
        assertFalse(SourceVersions.same(sources("{id: a, oldVersion: \"null\", newVersion: \"null\"}"), "a"))
        assertFalse(SourceVersions.same(sources("{id: a, oldVersion: \"\", newVersion: \"\"}"), "a"))
        assertFalse(SourceVersions.same(sources("{id: a, oldVersion: 1.0}"), "a"))
        assertFalse(SourceVersions.same(sources("{id: a, newVersion: 1.0}"), "a"))
        assertFalse(SourceVersions.same(sources("{id: a, oldVersion: 1.0, newVersion: 1.0}"), "b"))
        assertFalse(SourceVersions.same(null, "a"))
        assertFalse(SourceVersions.same(RunFiles.yaml.readTree(""), "a"))
    }

    @Test
    fun `status und newVersion kommen aus dem Eintrag der Quelle`() {
        val s = sources("{id: a, newVersion: 2.1.0, status: unverändert}", "{id: b, status: neu}")
        assertEquals("unverändert", SourceVersions.status(s, "a"))
        assertEquals("neu", SourceVersions.status(s, "b"))
        assertNull(SourceVersions.status(s, "c"))
        assertEquals("2.1.0", SourceVersions.newVersion(s, "a"))
        assertNull(SourceVersions.newVersion(s, "b"))
        assertNull(SourceVersions.newVersion(null, "a"))
    }

    @Test
    fun `eine Version mit Sonderzeichen, Zeilenumbruch oder über 40 Zeichen zählt als unklar, genau 40 Zeichen sind erlaubt`() {
        for (bad in listOf("2 0", "2.0\\nx: y", "a".repeat(41), "2.0;rm", "2.0#x")) {
            assertNull(SourceVersions.newVersion(sources("{id: a, newVersion: \"$bad\"}"), "a"), bad)
        }
        assertEquals("a".repeat(40), SourceVersions.newVersion(sources("{id: a, newVersion: ${"a".repeat(40)}}"), "a"))
        assertEquals("1.9.1-rc+2_x", SourceVersions.newVersion(sources("{id: a, newVersion: 1.9.1-rc+2_x}"), "a"))
    }

    @Test
    fun `der status wird ohne Rand-Leerraum gelesen, die Schreibweise zählt`() {
        val s = sources("{id: a, status: \" unverändert \"}", "{id: b, status: Unverändert}")
        assertEquals("unverändert", SourceVersions.status(s, "a"))
        assertEquals("Unverändert", SourceVersions.status(s, "b"))
    }

    @Test
    fun `read liefert null ohne Datei und inScope kennt nur Quellen aus scope yaml`() {
        assertNull(SourceVersions.read(dir.resolve("fehlt.yaml")))
        dir.resolve("leer.yaml").writeText("")
        assertFalse(SourceVersions.inScope(SourceVersions.read(dir.resolve("leer.yaml")), "a"))
        dir.resolve("kaputt.yaml").writeText("sources: [")
        assertThrows<Exception> { SourceVersions.read(dir.resolve("kaputt.yaml")) }
        dir.resolve("scope.yaml").writeText("mode: korrektur\nsources:\n  - {id: a, url: x}\nentries: []\n")
        val scope = SourceVersions.read(dir.resolve("scope.yaml"))
        assertTrue(SourceVersions.inScope(scope, "a"))
        assertFalse(SourceVersions.inScope(scope, "b"))
        assertFalse(SourceVersions.inScope(null, "a"))
        assertFalse(SourceVersions.inScope(RunFiles.yaml.readTree("mode: neu\n"), "a"))
    }
}
