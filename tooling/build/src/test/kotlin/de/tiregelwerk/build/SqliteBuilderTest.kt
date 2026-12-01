package de.tiregelwerk.build

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import kotlin.io.path.copyTo
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.walk
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SqliteBuilderTest {
    private val fixtures = Path.of("../model/src/test/resources/fixtures").toAbsolutePath().normalize()
    private val schemaDir = Path.of("../../schema").toAbsolutePath().normalize()

    private fun repoCopy(): Path {
        val dir = Files.createTempDirectory("repo")
        fixtures.walk().filter { Files.isRegularFile(it) }.forEach {
            val target = dir.resolve(it.relativeTo(fixtures).toString())
            Files.createDirectories(target.parent)
            it.copyTo(target)
        }
        schemaDir.walk().filter { Files.isRegularFile(it) }.forEach {
            val target = dir.resolve("schema").resolve(it.relativeTo(schemaDir).toString())
            Files.createDirectories(target.parent)
            it.copyTo(target)
        }
        return dir
    }

    private fun <T> Path.query(
        sql: String,
        read: (java.sql.ResultSet) -> T,
    ): List<T> =
        DriverManager.getConnection("jdbc:sqlite:$this").use { db: Connection ->
            db.createStatement().use { s ->
                val rs = s.executeQuery(sql)
                generateSequence { if (rs.next()) read(rs) else null }.toList()
            }
        }

    private fun Path.strings(sql: String) = query(sql) { it.getString(1) }

    private fun built(): Path {
        val root = repoCopy()
        return SqliteBuilder.build(root, root.resolve("site"))
    }

    @Test
    fun `builds both databases under site v version`() {
        val dir = built()
        assertEquals("2026.12.0", dir.fileName.toString())
        assertTrue(dir.resolve("ti.sqlite").exists())
        assertTrue(dir.resolve("ti-archive.sqlite").exists())
    }

    @Test
    fun `meta table carries version date and archive limit in both databases`() {
        val dir = built()
        listOf("ti.sqlite", "ti-archive.sqlite").forEach {
            assertEquals(
                listOf("archive_after_months=24", "date=2026-12-01", "version=2026.12.0"),
                dir.resolve(it).strings("SELECT key || '=' || value FROM meta ORDER BY key"),
            )
        }
    }

    @Test
    fun `fts5 finds component by alias`() {
        val db = built().resolve("ti.sqlite")
        assertEquals(listOf("bsp-terminal"), db.strings("SELECT id FROM search WHERE search MATCH '\"Beispiel-KT\"'"))
    }

    @Test
    fun `previous text is in states but not searchable`() {
        val db = built().resolve("ti.sqlite")
        assertEquals(emptyList(), db.strings("SELECT id FROM search WHERE search MATCH 'mehreren'"))
        assertEquals(
            listOf("bsp-terminal"),
            db.strings("SELECT entity_id FROM states WHERE summary LIKE '%mehreren Zugängen%'"),
        )
        assertEquals(listOf("2017-01-01|2026-12-31"), db.strings("SELECT valid_from || '|' || valid_until FROM states"))
    }

    @Test
    fun `sources are searchable by title`() {
        val db = built().resolve("ti.sqlite")
        assertEquals(listOf("gemSpec_Beispiel"), db.strings("SELECT id FROM search WHERE search MATCH '\"Beispiel-Spezifikation\"'"))
    }

    @Test
    fun `retired entries stay out of the search in data`() {
        val root = repoCopy()
        val file = root.resolve("data/model/components/bsp-zugang.yaml")
        file.writeText(file.readText().replace("status: bestätigt", "status: entfallen\nvalidUntil: 2026-06-30"))
        val dir = SqliteBuilder.build(root, root.resolve("site"))
        val db = dir.resolve("ti.sqlite")
        assertEquals(listOf("bsp-zugang"), db.strings("SELECT id FROM components WHERE status = 'entfallen'"))
        assertEquals(emptyList(), db.strings("SELECT id FROM search WHERE search MATCH 'Beispielzugang'"))
    }

    @Test
    fun `archive entry only in archive database`() {
        val dir = built()
        assertEquals(emptyList(), dir.resolve("ti.sqlite").strings("SELECT id FROM components WHERE id = 'bsp-altgeraet'"))
        assertEquals(emptyList(), dir.resolve("ti.sqlite").strings("SELECT id FROM search WHERE search MATCH 'Altgerät'"))
        val archive = dir.resolve("ti-archive.sqlite")
        assertEquals(listOf("bsp-altgeraet"), archive.strings("SELECT id FROM components"))
        assertEquals(listOf("bsp-altgeraet"), archive.strings("SELECT id FROM search WHERE search MATCH 'Altgerät'"))
    }

    @Test
    fun `stores validity status revision and last change`() {
        val db = built().resolve("ti.sqlite")
        val row =
            db.strings(
                "SELECT status||'|'||valid_from||'|'||ifnull(valid_until,'-')||'|'||revision||'|'||change_type||'|'||change_date||'|'||change_note FROM components WHERE id='bsp-terminal'",
            )
        assertEquals(listOf("bestätigt|2027-01-01|-|2|spec|2026-12-03|Ab 2027 ist das Terminal nur noch mit einem Zugang gepairt."), row)
    }

    @Test
    fun `fills all tables and based_on`() {
        val db = built().resolve("ti.sqlite")
        listOf("sources", "facts", "components", "connections", "flows", "flow_steps", "rules", "based_on").forEach {
            assertTrue(db.strings("SELECT count(*) FROM $it").single().toInt() > 0, it)
        }
        assertEquals(listOf("F-BSP-001"), db.strings("SELECT fact_id FROM based_on WHERE entity_id='bsp-terminal'"))
    }

    @Test
    fun `rebuild overwrites existing files`() {
        val root = repoCopy()
        val dir = SqliteBuilder.build(root, root.resolve("site"))
        SqliteBuilder.build(root, root.resolve("site"))
        assertEquals(
            2,
            dir
                .resolve("ti.sqlite")
                .strings("SELECT count(*) FROM components")
                .single()
                .toInt(),
        )
    }

    @Test
    fun `run builds when valid`() {
        val root = repoCopy()
        assertEquals(0, run(arrayOf(root.toString()), PrintStream(ByteArrayOutputStream())))
        assertTrue(root.resolve("site/v/2026.12.0/ti.sqlite").exists())
    }

    @Test
    fun `run with version and date replaces meta from data`() {
        val root = repoCopy()
        val args = arrayOf(root.toString(), "--version", "2026.49.0", "--date", "2026-12-07")
        assertEquals(0, run(args, PrintStream(ByteArrayOutputStream())))
        assertFalse(root.resolve("site/v/2026.12.0").exists())
        val db = root.resolve("site/v/2026.49.0/ti.sqlite")
        assertEquals(listOf("2026.49.0"), db.strings("SELECT value FROM meta WHERE key = 'version'"))
        assertEquals(listOf("2026-12-07"), db.strings("SELECT value FROM meta WHERE key = 'date'"))
        val versions = JsonBuilder.mapper.readTree(root.resolve("site/versions.json").toFile())
        assertEquals("2026.49.0", versions["latest"].asText())
    }

    @Test
    fun `run rejects version with path segments before writing anything`() {
        val root = repoCopy()
        val out = ByteArrayOutputStream()
        assertEquals(1, run(arrayOf(root.toString(), "--version", "../x"), PrintStream(out)))
        assertTrue(out.toString().contains("Build abgebrochen: Ungültige Version: ../x"), out.toString())
        assertFalse(root.resolve("site").exists())
    }

    @Test
    fun `build rejects a given version outside the allowed characters`() {
        val root = repoCopy()
        val e = assertFailsWith<IllegalArgumentException> { SqliteBuilder.build(root, root.resolve("site"), version = "../x") }
        assertEquals("Ungültige Version: ../x", e.message)
        assertFalse(root.resolve("site").exists())
    }

    @Test
    fun `run names the reason for invalid date, missing option values and unknown options`() {
        listOf(
            arrayOf("--date", "07.12.2026") to "--date erwartet JJJJ-MM-TT: 07.12.2026",
            arrayOf("--version") to "--version ohne Wert",
            arrayOf("--date") to "--date ohne Wert",
            arrayOf("--previous") to "--previous ohne Wert",
            arrayOf("--versoin", "2026.49.0") to "unbekannte Option --versoin",
        ).forEach { (extra, expected) ->
            val root = repoCopy()
            val out = ByteArrayOutputStream()
            assertEquals(1, run(arrayOf(root.toString()) + extra, PrintStream(out)), extra.joinToString(" "))
            assertTrue(out.toString().contains("Build abgebrochen: $expected"), out.toString())
            assertFalse(root.resolve("site").exists())
        }
    }

    @Test
    fun `run with previous before root compares against the given version folder`() {
        val quiet = PrintStream(ByteArrayOutputStream())
        val a = repoCopy()
        assertEquals(0, run(arrayOf(a.toString(), "--version", "2026.48.0"), quiet))
        val b = repoCopy()
        val args = arrayOf("--previous", a.resolve("site/v/2026.48.0").toString(), b.toString(), "--version", "2026.49.0")
        assertEquals(0, run(args, quiet))
        val changes = JsonBuilder.mapper.readTree(b.resolve("site/v/2026.49.0/changes.json").toFile())
        assertEquals("2026.48.0", changes["previous"].asText())
    }

    @Test
    fun `run site-only writes site files from existing versions without building`() {
        val root = repoCopy()
        assertEquals(0, run(arrayOf(root.toString()), PrintStream(ByteArrayOutputStream())))
        val site = root.resolve("site").toFile()
        listOf("versions.json", "latest", "index.html", "llms.txt", "schema").forEach { site.resolve(it).deleteRecursively() }
        root.resolve("data/model/components/bsp-zugang.yaml").writeText("id: kaputt\n")
        assertEquals(0, run(arrayOf(root.toString(), "--site-only"), PrintStream(ByteArrayOutputStream())))
        assertTrue(root.resolve("site/latest/ti.sqlite").exists())
        assertTrue(root.resolve("site/index.html").exists())
        assertTrue(root.resolve("site/llms.txt").exists())
        assertTrue(
            site
                .resolve("schema")
                .list()
                .orEmpty()
                .isNotEmpty(),
        )
        assertEquals(
            listOf("2026.12.0"),
            site
                .resolve("v")
                .list()
                .orEmpty()
                .toList(),
        )
        assertTrue(Files.readString(root.resolve("site/versions.json")).contains("2026.12.0"))
    }

    @Test
    fun `run site-only fails without site v`() {
        val root = repoCopy()
        val out = ByteArrayOutputStream()
        assertEquals(1, run(arrayOf(root.toString(), "--site-only"), PrintStream(out)))
        assertTrue(out.toString().contains("fehlt"), out.toString())
        assertFalse(root.resolve("site/versions.json").exists())
    }

    @Test
    fun `run site-only fails when site v exists but is empty`() {
        val root = repoCopy()
        Files.createDirectories(root.resolve("site/v"))
        val out = ByteArrayOutputStream()
        assertEquals(1, run(arrayOf(root.toString(), "--site-only"), PrintStream(out)))
        assertTrue(out.toString().contains("Keine Version unter"), out.toString())
        assertFalse(root.resolve("site/versions.json").exists())
    }

    @Test
    fun `run aborts on validation errors without writing`() {
        val root = repoCopy()
        root.resolve("data/model/components/bsp-zugang.yaml").writeText("id: kaputt\n")
        val out = ByteArrayOutputStream()
        assertEquals(1, run(arrayOf(root.toString()), PrintStream(out)))
        assertFalse(root.resolve("site").exists())
    }

    @Test
    fun `archived earlier states with the id of a data entry become states`() {
        val root = repoCopy()
        val src = root.resolve("data/model/components/bsp-terminal.yaml").readText().substringBefore("previous:")

        fun archived(
            year: String,
            from: String,
            until: String,
        ) {
            val f = root.resolve("archive/$year/model/components/bsp-terminal.yaml")
            Files.createDirectories(f.parent)
            f.writeText(src.replace("validFrom: 2027-01-01\n", "validFrom: $from\n").replace("validUntil: null", "validUntil: $until"))
        }
        archived("2023", "2017-01-01", "2023-12-31")
        archived("2024", "2024-01-01", "2024-12-31")
        val dir = SqliteBuilder.build(root, root.resolve("site"))
        val arc = dir.resolve("ti-archive.sqlite")
        assertEquals(listOf("bsp-terminal"), arc.strings("SELECT id FROM components WHERE id = 'bsp-terminal'"))
        assertEquals(listOf("2024-01-01"), arc.strings("SELECT valid_from FROM states WHERE entity_id = 'bsp-terminal'"))
        assertEquals(1, arc.strings("SELECT id FROM search WHERE id = 'bsp-terminal'").size)
    }

    @Test
    fun `locator am Fakt steht als JSON in der Spalte, ohne locator ist sie leer`() {
        val root = repoCopy()
        val facts = root.resolve("data/facts/gemSpec_Beispiel.yaml")
        val old = "  statement: Ein Beispielterminal ist gleichzeitig nur mit einem Zugang gepairt.\n"
        facts.writeText(
            facts.readText().replace(
                old,
                old +
                    "  locator: { page: 42, requirement: A_90001, keyword: MUSS, link: \"https://gemspec.gematik.de/docs/gemSpec/gemSpec_Beispiel/gemSpec_Beispiel_V1.0.0/#A_90001\" }\n",
            ),
        )
        val db = SqliteBuilder.build(root, root.resolve("site")).resolve("ti.sqlite")
        assertEquals(
            listOf(
                """{"page":42,"requirement":"A_90001","keyword":"MUSS","link":"https://gemspec.gematik.de/docs/gemSpec/gemSpec_Beispiel/gemSpec_Beispiel_V1.0.0/#A_90001"}""",
            ),
            db.strings("SELECT locator FROM facts WHERE id = 'F-BSP-001'"),
        )
        assertEquals(listOf("keiner"), db.strings("SELECT COALESCE(locator, 'keiner') FROM facts WHERE id = 'F-BSP-002'"))
    }
}
