package de.tiregelwerk.build

import com.fasterxml.jackson.databind.JsonNode
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.moveTo
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.walk
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SiteBuilderTest {
    private val fixtures = Path.of("../model/src/test/resources/fixtures").toAbsolutePath().normalize()
    private val schemaDir = Path.of("../../schema").toAbsolutePath().normalize()

    private fun repoCopy(): Path {
        val dir = Files.createTempDirectory("repo")
        listOf(fixtures to "", schemaDir to "schema").forEach { (src, prefix) ->
            src.walk().filter { Files.isRegularFile(it) }.forEach {
                val target = dir.resolve(prefix).resolve(it.relativeTo(src).toString())
                Files.createDirectories(target.parent)
                it.copyTo(target)
            }
        }
        return dir
    }

    private fun Path.build(previous: Path? = null): Path {
        val site = resolve("site")
        val dir = SqliteBuilder.build(this, site)
        SiteBuilder.build(this, site, dir, previous)
        return dir
    }

    private fun Path.json(): JsonNode = JsonBuilder.mapper.readTree(toFile())

    private fun Path.edit(
        file: String,
        from: String,
        to: String,
    ) = resolve(file).let { it.writeText(it.readText().replace(from, to)) }

    @Test
    fun `resolves references to id and name`() {
        val api = repoCopy().build().resolve("api")
        val flow = api.resolve("flows/bsp-karte-lesen.json").json()
        assertEquals("""{"id":"bsp-zugang","name":"Beispielzugang"}""", flow["steps"][0]["from"].toString())
        assertEquals("bsp-terminal-zugang", flow["steps"][0]["via"]["id"].asText())
        assertEquals("Terminal und Zugang sprechen SICCT über das LAN.", flow["steps"][0]["via"]["name"].asText())
        assertEquals("F-BSP-003", flow["basedOn"][0]["id"].asText())
        val con = api.resolve("connections/bsp-terminal-zugang.json").json()
        assertEquals("Beispielterminal", con["a"]["name"].asText())
        assertEquals("Beispielzugang", con["b"]["name"].asText())
        assertEquals("Beispiel-Spezifikation", api.resolve("facts/F-BSP-001.json").json()["source"]["name"].asText())
        assertEquals("Beispielterminal", api.resolve("rules/bsp-ein-zugang-je-terminal.json").json()["subjects"][0]["name"].asText())
        assertEquals("F-BSP-001", api.resolve("components/bsp-terminal.json").json()["previous"][0]["basedOn"][0]["id"].asText())
    }

    @Test
    fun `fact json has locator only when set`() {
        val root = repoCopy()
        val old = "  statement: Ein Beispielterminal ist gleichzeitig nur mit einem Zugang gepairt.\n"
        root.edit("data/facts/gemSpec_Beispiel.yaml", old, old + "  locator: { page: 42, keyword: MUSS }\n")
        val api = root.build().resolve("api")
        assertEquals("""{"page":42,"keyword":"MUSS"}""", api.resolve("facts/F-BSP-001.json").json()["locator"].toString())
        assertEquals(false, api.resolve("facts/F-BSP-002.json").json().has("locator"))
    }

    @Test
    fun `json has no nulls and no empty values`() {
        val dir = repoCopy().build()
        val files = dir.walk().filter { it.toString().endsWith(".json") }.toList()
        assertTrue(files.size > 10)
        files.forEach { f ->
            fun check(n: JsonNode) {
                assertFalse(n.isNull, "null in $f")
                if (n.isContainerNode && f.fileName.toString() != "changes.json") assertTrue(n.size() > 0, "leer in $f")
                n.forEach(::check)
            }
            check(f.json())
        }
        assertFalse(dir.resolve("api/components/bsp-zugang.json").readText().contains("validUntil"))
    }

    @Test
    fun `index lists only current entries`() {
        val index = repoCopy().build().resolve("index.json").json()
        val ids = index.map { it["id"].asText() }
        assertFalse("bsp-altgeraet" in ids)
        val terminal = index.single { it["id"].asText() == "bsp-terminal" }
        assertEquals("component", terminal["kind"].asText())
        assertEquals("Beispielterminal", terminal["name"].asText())
        assertEquals("bestätigt", terminal["status"].asText())
    }

    @Test
    fun `without previous version everything is neu`() {
        val dir = repoCopy().build()
        val changes = dir.resolve("changes.json").json()
        assertFalse(changes.has("previous"))
        assertTrue(changes["changes"].all { it["change"].asText() == "neu" })
        assertTrue(changes["changes"].any { it["id"].asText() == "bsp-terminal" })
    }

    @Test
    fun `diff separates spec korrektur neu entfallen and archiviert`() {
        val root = repoCopy()
        root.build()
        root.edit("data/meta.yaml", "2026.12.0", "2026.12.1")
        root.edit(
            "data/model/components/bsp-zugang.yaml",
            "revision: 1\nlastChange: { type: neu, date: 2026-11-28 }",
            "revision: 2\nlastChange: { type: spec, date: 2027-01-05, note: Neue Frist. }",
        )
        root.edit(
            "data/model/connections/bsp-terminal-zugang.yaml",
            "revision: 1\nlastChange: { type: neu, date: 2026-11-28 }",
            "revision: 2\nlastChange: { type: korrektur, date: 2027-01-05, note: Tippfehler. }",
        )
        root.edit(
            "data/model/flows/bsp-karte-lesen.yaml",
            "status: bestätigt\nvalidFrom: 2020-01-01\nrevision: 1\nlastChange: { type: neu, date: 2026-11-28 }",
            "status: entfallen\nvalidFrom: 2020-01-01\nvalidUntil: 2027-01-01\nrevision: 2\nlastChange: { type: spec, date: 2027-01-05, note: Entfällt. }",
        )
        root.resolve("archive/2026/model/rules").createDirectories()
        root
            .resolve(
                "data/model/rules/bsp-ein-zugang-je-terminal.yaml",
            ).moveTo(root.resolve("archive/2026/model/rules/bsp-ein-zugang-je-terminal.yaml"))
        root.resolve("data/model/components/bsp-neu.yaml").writeText(
            root.resolve("data/model/components/bsp-zugang.yaml").readText().replace("id: bsp-zugang", "id: bsp-neu"),
        )
        val changes = root.build().resolve("changes.json").json()
        assertEquals("2026.12.0", changes["previous"].asText())
        val byId = changes["changes"].associateBy { it["id"].asText() }
        assertEquals(
            mapOf(
                "bsp-zugang" to "spec",
                "bsp-terminal-zugang" to "korrektur",
                "bsp-karte-lesen" to "entfallen",
                "bsp-ein-zugang-je-terminal" to "archiviert",
                "bsp-neu" to "neu",
            ),
            byId.mapValues { it.value["change"].asText() },
        )
        assertEquals("Neue Frist.", byId.getValue("bsp-zugang")["note"].asText())
        assertEquals("Tippfehler.", byId.getValue("bsp-terminal-zugang")["note"].asText())
        assertFalse(byId.getValue("bsp-neu").has("note"))
    }

    @Test
    fun `previous can be given explicitly`() {
        val root = repoCopy()
        val first = root.build()
        root.edit("data/meta.yaml", "2026.12.0", "2026.12.1")
        val changes = root.build(previous = first).resolve("changes.json").json()
        assertEquals(0, changes["changes"].size())
    }

    @Test
    fun `versions are sorted by calver newest first and latest is a copy`() {
        val root = repoCopy()
        root.build()
        listOf("2026.12.10", "2026.12.9").forEach {
            root.edit("data/meta.yaml", Regex("""2026\.12\.\d+""").find(root.resolve("data/meta.yaml").readText())!!.value, it)
            root.build()
        }
        val site = root.resolve("site")
        val versions = site.resolve("versions.json").json()
        assertEquals(listOf("2026.12.10", "2026.12.9", "2026.12.0"), versions["versions"].map { it.asText() })
        assertEquals("2026.12.10", versions["latest"].asText())
        assertEquals(
            site.resolve("v/2026.12.10/index.json").readText(),
            site.resolve("latest/index.json").readText(),
        )
        assertTrue(site.resolve("latest/api/components/bsp-terminal.json").exists())
    }

    @Test
    fun `writes llms txt schema index html and runs placeholder`() {
        val root = repoCopy()
        root.build()
        val site = root.resolve("site")
        val llms = site.resolve("llms.txt").readText()
        listOf("latest/index.json", "versions.json", "schema/", "MCP").forEach { assertTrue(llms.contains(it), it) }
        assertEquals(schemaDir.resolve("fact.json").readText(), site.resolve("schema/fact.json").readText())
        assertTrue(site.resolve("index.html").readText().contains("llms.txt"))
        site.resolve("runs/latest.json").writeText("""{"x":1}""")
        root.build()
        assertEquals("""{"x":1}""", site.resolve("runs/latest.json").readText())
    }

    /** Issue #41: Gleiche Daten ergeben in zwei getrennten Builds dieselben Dateien, Byte für Byte. */
    @Test
    fun `zwei Builds derselben Daten sind bytegleich`() {
        fun files(root: Path): Map<String, List<Byte>> {
            root.build()
            val site = root.resolve("site")
            return site
                .walk()
                .filter { Files.isRegularFile(it) }
                .associate { it.relativeTo(site).toString() to Files.readAllBytes(it).toList() }
        }
        val first = files(repoCopy())
        val second = files(repoCopy())
        assertEquals(first.keys.sorted(), second.keys.sorted())
        assertTrue(first.keys.any { it.endsWith(".sqlite") } && first.keys.any { it.endsWith(".json") })
        assertEquals(emptyList(), first.keys.filter { first[it] != second[it] }.sorted(), "Dateien weichen ab")
    }
}
