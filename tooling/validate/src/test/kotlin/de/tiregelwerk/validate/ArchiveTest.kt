package de.tiregelwerk.validate

import de.tiregelwerk.model.CatalogLoader
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.io.path.copyTo
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.walk
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ArchiveTest {
    private val fixtures = Path.of("../model/src/test/resources/fixtures").toAbsolutePath().normalize()
    private val schemaDir = Path.of("../../schema").toAbsolutePath().normalize()
    private val today = LocalDate.parse("2027-06-01")

    private val entry =
        """
        id: %s
        name: Altgerät
        kind: device
        summary: Test.
        aliases: [AG]
        basedOn: [%s]
        status: entfallen
        validFrom: 2010-01-01
        validUntil: %s
        revision: 3
        lastChange: { type: spec, date: 2025-01-02, note: Zulassung ist ausgelaufen. }
        """.trimIndent()

    /** Fixture-Kopie mit: altem/jungem `entfallen`-Eintrag, altem/jungem `previous:`-Stand, ungebrauchtem/gebrauchtem Fakt und Quelle. */
    private fun repo(): Path {
        val dir = Files.createTempDirectory("repo")
        fixtures.walk().filter { Files.isRegularFile(it) }.forEach {
            val target = dir.resolve(it.relativeTo(fixtures).toString())
            Files.createDirectories(target.parent)
            it.copyTo(target)
        }
        val terminal = dir.resolve("data/model/components/bsp-terminal.yaml")
        terminal.writeText(
            terminal.readText().replace(
                "previous:\n  - validFrom: 2017-01-01\n    validUntil: 2026-12-31\n",
                "previous:\n  - validFrom: 2017-01-01\n    validUntil: 2024-12-31\n    summary: Liest Karten, ohne Pairing.\n" +
                    "    basedOn: [F-BSP-001]\n    status: bestätigt\n  - validFrom: 2025-01-01\n    validUntil: 2026-12-31\n",
            ),
        )
        val components = dir.resolve("data/model/components")
        components.resolve("bsp-alt.yaml").writeText(entry.format("bsp-alt", "F-ALT-001", "2024-06-30"))
        components.resolve("bsp-jung.yaml").writeText(entry.format("bsp-jung", "F-BSP-002", "2026-06-30"))
        val facts = dir.resolve("data/facts/gemSpec_Beispiel.yaml")
        facts.writeText(
            facts.readText() +
                "- id: F-BSP-004\n  source: gemSpec_Beispiel\n  section: \"9\"\n  statement: Nur der alte Eintrag stützt sich darauf.\n" +
                "  revision: 1\n  lastChange: { type: neu, date: 2026-11-28 }\n",
        )
        val alt = dir.resolve("data/sources/gemSpec_Beispiel.yaml").readText()
        dir.resolve("data/sources/gemSpec_Alt.yaml").writeText(alt.replace("gemSpec_Beispiel", "gemSpec_Alt").replace("BSP", "ALT"))
        dir.resolve("data/facts/gemSpec_Alt.yaml").writeText(
            "- id: F-ALT-001\n  source: gemSpec_Alt\n  section: \"1\"\n  statement: Alte Quelle, nur vom alten Eintrag genutzt.\n" +
                "  revision: 1\n  lastChange: { type: neu, date: 2026-11-28 }\n",
        )
        // F-BSP-004 stützt zusätzlich den alten Eintrag; danach braucht ihn in data/ niemand mehr.
        components.resolve("bsp-alt.yaml").let { it.writeText(it.readText().replace("[F-ALT-001]", "[F-ALT-001, F-BSP-004]")) }
        return dir
    }

    private fun snapshot(root: Path) =
        root.walk().filter { Files.isRegularFile(it) }.associate {
            it.relativeTo(root).toString() to
                it.readText()
        }

    private fun run(
        root: Path,
        vararg opts: String,
    ): String {
        val buf = ByteArrayOutputStream()
        assertEquals(0, runArchive(arrayOf(*opts, "--today", today.toString(), root.toString()), PrintStream(buf)))
        return buf.toString()
    }

    @Test
    fun `dry run lists moves and changes nothing`() {
        val root = repo()
        val before = snapshot(root)
        val out = run(root, "--dry-run")
        assertTrue("bsp-alt.yaml -> archive/2024/model/components/bsp-alt.yaml" in out, out)
        assertTrue("previous-Stand bis 2024-12-31" in out, out)
        assertEquals(before, snapshot(root))
    }

    @Test
    fun `moves the right things and leaves valid data and archive`() {
        val root = repo()
        run(root)
        assertEquals(emptyList(), Validator.validate(root, schemaDir, today))

        fun at(p: String) = root.resolve(p)
        // entfallen: alt wandert (Jahr von validUntil), jung bleibt
        assertFalse(at("data/model/components/bsp-alt.yaml").exists())
        assertTrue(at("archive/2024/model/components/bsp-alt.yaml").exists())
        assertTrue(at("data/model/components/bsp-jung.yaml").exists())
        assertTrue("revision: 3" in at("archive/2024/model/components/bsp-alt.yaml").readText())
        // previous: alter Stand wandert, junger bleibt, Eintrag bleibt
        val repo = CatalogLoader.load(root)
        val terminal = repo.data.components.single { it.id == "bsp-terminal" }
        assertEquals(listOf("2025-01-01"), terminal.previous.map { it.validFrom.toString() })
        assertEquals(2, terminal.revision)
        val old = repo.archive.components.single { it.id == "bsp-terminal" }
        assertEquals("2024-12-31", old.validUntil.toString())
        assertEquals("Liest Karten, ohne Pairing.", old.summary)
        assertEquals(2, old.revision)
        // Fakten und Quellen
        assertEquals(listOf("F-BSP-001", "F-BSP-002", "F-BSP-003"), repo.data.facts.map { it.id })
        assertEquals(
            listOf("F-ALT-001", "F-BSP-004"),
            repo.archive.facts
                .map { it.id }
                .sorted(),
        )
        assertTrue(at("archive/2027/facts/gemSpec_Alt.yaml").exists())
        assertFalse(at("data/facts/gemSpec_Alt.yaml").exists())
        assertEquals(listOf("gemSpec_Beispiel"), repo.data.sources.map { it.id })
        assertNotNull(repo.archive.sources.singleOrNull { it.id == "gemSpec_Alt" })
    }

    @Test
    fun `second run changes nothing`() {
        val root = repo()
        run(root)
        val after = snapshot(root)
        assertEquals("nichts zu archivieren\n", run(root).replace("\r", ""))
        assertEquals(after, snapshot(root))
    }

    @Test
    fun `entfallen entry still referenced from data stays`() {
        val root = repo()
        val rule = root.resolve("data/model/rules/bsp-ein-zugang-je-terminal.yaml")
        assertTrue("subjects: [bsp-terminal" in rule.readText(), rule.readText())
        rule.writeText(rule.readText().replace("subjects: [bsp-terminal", "subjects: [bsp-alt, bsp-terminal"))
        run(root)
        assertTrue(root.resolve("data/model/components/bsp-alt.yaml").exists())
        assertEquals(
            emptyList(),
            Validator.validate(root, schemaDir, today).filter {
                it.severity == Severity.ERROR &&
                    "archive" in it.toString()
            },
        )
    }

    @Test
    fun `no match prints message`() {
        val buf = ByteArrayOutputStream()
        assertEquals(0, runArchive(arrayOf("--dry-run", "--today", "2026-12-01", fixtures.toString()), PrintStream(buf)))
        assertTrue("nichts zu archivieren" in buf.toString())
    }
}
