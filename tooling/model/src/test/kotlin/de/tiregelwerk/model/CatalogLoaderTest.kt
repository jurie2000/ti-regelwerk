package de.tiregelwerk.model

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.exc.MismatchedInputException
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.SchemaRegistryConfig
import com.networknt.schema.SpecificationVersion
import com.networknt.schema.path.PathType
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.io.path.extension
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CatalogLoaderTest {
    private val fixtures: Path = Path.of(javaClass.getResource("/fixtures")!!.toURI())
    private val schemaDir: Path = Path.of("../../schema").toAbsolutePath().normalize()

    // Wie schemaRegistry() in tooling/validate (dort internal; model darf validate nicht nutzen, sonst Zyklus).
    private val schemas =
        SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12) {
            it.schemaRegistryConfig(SchemaRegistryConfig.builder().pathType(PathType.JSON_PATH).build())
        }

    private fun errors(
        schema: String,
        node: JsonNode,
    ): Set<String> =
        schemas
            .getSchema(schemaDir.resolve("$schema.json").readText())
            .validate(node)
            .map { "${it.instanceLocation}: ${it.message}" }
            .toSet()

    private fun nodes(file: Path): List<JsonNode> {
        val root = CatalogLoader.yaml.readTree(file.toFile())
        return if (root.isArray) root.toList() else listOf(root)
    }

    @Test
    fun `loads data and archive separately`() {
        val repo = CatalogLoader.load(fixtures)
        assertEquals("2026.12.0", repo.data.meta?.version)
        assertEquals(1, repo.data.sources.size)
        assertEquals(3, repo.data.facts.size)
        assertEquals(2, repo.data.components.size)
        assertEquals(1, repo.data.connections.size)
        assertEquals(
            2,
            repo.data.flows
                .single()
                .steps.size,
        )
        assertEquals(1, repo.data.rules.size)
        assertEquals(listOf("bsp-altgeraet"), repo.archive.components.map { it.id })
        assertEquals(
            Status.ENTFALLEN,
            repo.archive.components
                .single()
                .status,
        )
    }

    @Test
    fun `every fixture satisfies its schema`() {
        val byDir =
            mapOf(
                "data/sources" to "source",
                "data/facts" to "fact",
                "data/model/components" to "component",
                "data/model/connections" to "connection",
                "data/model/flows" to "flow",
                "data/model/rules" to "rule",
                "archive/2026/model/components" to "component",
            )
        byDir.forEach { (dir, schema) ->
            Files.list(fixtures.resolve(dir)).use { files ->
                files.filter { it.extension == "yaml" }.forEach { file ->
                    nodes(file).forEach { assertEquals(emptySet(), errors(schema, it), "$file") }
                }
            }
        }
        assertEquals(emptySet(), errors("meta", nodes(fixtures.resolve("data/meta.yaml")).single()))
    }

    @Test
    fun `missing required field fails schema and loader`() {
        val file = fixtures.resolve("data/model/components/bsp-zugang.yaml")
        val broken =
            file
                .readText()
                .lines()
                .filterNot { it.startsWith("summary:") }
                .joinToString("\n")

        val node = CatalogLoader.yaml.readTree(broken)
        assertTrue(errors("component", node).any { it.startsWith("$: ") && "'summary'" in it }, "${errors("component", node)}")

        val root = Files.createTempDirectory("broken")
        val dir = Files.createDirectories(root.resolve("data/model/components"))
        dir.resolve("bsp-zugang.yaml").writeText(broken)
        assertFailsWith<MismatchedInputException> { CatalogLoader.load(root) }
    }

    @Test
    fun `spec or korrektur change without note fails schema`() {
        val node = nodes(fixtures.resolve("data/model/components/bsp-terminal.yaml")).single()
        (node.get("lastChange") as com.fasterxml.jackson.databind.node.ObjectNode).remove("note")
        assertTrue(errors("component", node).isNotEmpty())
    }

    @Test
    fun `stateAt returns the state valid on the date`() {
        val terminal =
            CatalogLoader
                .load(fixtures)
                .data.components
                .single { it.id == "bsp-terminal" }

        val old = assertNotNull(terminal.stateAt(LocalDate.parse("2026-06-01")))
        assertEquals("Liest Karten, gepairt mit mehreren Zugängen.", old.summary)
        assertEquals("Beispielterminal", old.name)
        assertEquals(LocalDate.parse("2026-12-31"), old.validUntil)

        val current = assertNotNull(terminal.stateAt(LocalDate.parse("2027-01-01")))
        assertEquals("Liest Karten und ist mit genau einem Zugang gepairt.", current.summary)

        assertNull(terminal.stateAt(LocalDate.parse("2016-12-31")))
    }
}
