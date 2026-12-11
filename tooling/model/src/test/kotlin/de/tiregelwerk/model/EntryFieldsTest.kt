package de.tiregelwerk.model

import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EntryFieldsTest {
    private val data: Path = Path.of("../../rules/referenz/data").toAbsolutePath().normalize()

    private fun tree(text: String) = CatalogLoader.yaml.readTree(text)

    @Test
    fun `basedOn nennt aktuellen Stand, frühere Stände und Ablaufschritte`() {
        val node =
            tree(
                """
                id: x
                basedOn: [F-A-001]
                previous:
                  - {validFrom: 2026-01-01, basedOn: [F-A-002]}
                steps:
                  - {n: 1, basedOn: [F-A-003]}
                """.trimIndent(),
            )
        assertEquals(listOf("F-A-001", "F-A-002", "F-A-003"), EntryFields.basedOnIds(node))
        assertEquals(emptyList(), EntryFields.basedOnIds(tree("id: y")))
    }

    @Test
    fun `typisiertes Modell und YAML-Baum liefern dieselben Fakten`() {
        val catalog = CatalogLoader.loadTree(data)
        val typed = (catalog.components + catalog.connections + catalog.flows + catalog.rules).associateBy { it.id }
        var compared = 0
        Files.walk(data.resolve("model")).use { s ->
            s.filter { it.extension == "yaml" }.forEach { p ->
                val node = CatalogLoader.yaml.readTree(p.toFile())
                val entry = typed.getValue(node.path("id").asText())
                assertEquals(EntryFields.basedOnIds(node), EntryFields.basedOnIds(entry), p.toString())
                compared++
            }
        }
        assertTrue(compared >= 4, "zu wenige Einträge verglichen: $compared")
        assertTrue(catalog.flows.any { f -> f.steps.any { it.basedOn.isNotEmpty() } }, "kein Ablauf mit basedOn in den Referenz-Einträgen")
    }

    @Test
    fun `lastChange type fehlt oder steht da`() {
        assertEquals("korrektur", EntryFields.lastChangeType(tree("lastChange: {type: korrektur, date: 2026-12-11}")))
        assertEquals("", EntryFields.lastChangeType(tree("id: x")))
    }
}
