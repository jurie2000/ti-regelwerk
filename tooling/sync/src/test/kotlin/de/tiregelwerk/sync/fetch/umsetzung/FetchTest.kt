package de.tiregelwerk.sync.fetch.umsetzung

import de.tiregelwerk.sync.copyFixtureData
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourcesChecker
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FetchTest {
    @TempDir
    lateinit var root: Path

    private val dir get() = root.resolve("runs/r1")

    /** Leere Fixtures: jeder Abruf scheitert hermetisch und ergibt `unklar`, ohne Netz. */
    private fun checker() = SourcesChecker(fixtures = root.resolve("fixtures").also { it.createDirectories() })

    @BeforeEach
    fun setup() {
        copyFixtureData(root)
        dir.createDirectories()
    }

    private fun auftrag(
        hints: String,
        keywords: String,
    ) = dir.resolve("auftrag.yaml").writeText("mode: spec\narea: x\nkeywords: $keywords\nsourceHints: $hints\n")

    private fun affected() = auftrag(hints = "[gemSpec_Beispiel]", keywords = "[gemSpec_Beispiel]")

    private fun unaffected() = auftrag(hints = "[gemSpec_Gibtsnicht]", keywords = "[zzz1, zzz2, zzz3]")

    @Test
    fun `mit betroffener Quelle entstehen scope yaml und sources yaml`() {
        affected()
        val r = Fetch.run(root, "r1", checker())
        assertFalse(r.nothingAffected)
        assertTrue(r.scope.sources.isNotEmpty())
        assertEquals(r.scope.sources.map { it.id }, assertNotNull(r.sources).map { it.id })
        assertTrue(dir.resolve("scope.yaml").exists())
        assertTrue(dir.resolve("sources.yaml").exists())
    }

    @Test
    fun `ohne betroffene Quelle wird nichts abgerufen`() {
        unaffected()
        val r = Fetch.run(root, "r1", checker())
        assertTrue(r.nothingAffected)
        assertNull(r.sources)
        assertTrue(dir.resolve("scope.yaml").exists())
        assertFalse(dir.resolve("sources.yaml").exists())
    }

    @Test
    fun `eine sources yaml aus einem früheren Durchlauf derselben Lauf-ID wird im Leerfall entfernt`() {
        affected()
        Fetch.run(root, "r1", checker())
        assertTrue(dir.resolve("sources.yaml").exists())

        unaffected()
        assertNull(Fetch.run(root, "r1", checker()).sources)
        assertFalse(dir.resolve("sources.yaml").exists())
    }

    @Test
    fun `scheitert scope, wird nichts abgerufen und nichts geschrieben`() {
        assertThrows<Exception> { Fetch.run(root, "r1", checker()) }
        assertFalse(dir.resolve("sources.yaml").exists())
    }
}
