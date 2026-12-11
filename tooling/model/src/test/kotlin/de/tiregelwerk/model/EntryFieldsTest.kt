package de.tiregelwerk.model

import com.fasterxml.jackson.module.kotlin.readValue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class EntryFieldsTest {
    private val data: Path = Path.of("../../rules/referenz/data").toAbsolutePath().normalize()

    private fun tree(text: String) = CatalogLoader.yaml.readTree(text)

    private val flowHead =
        "id: x\nname: X\nsummary: S\nstatus: bestätigt\nvalidFrom: 2026-01-01\nrevision: 1\nlastChange: {type: spec, date: 2026-12-01}\n"

    @Test
    fun `basedOn nennt aktuellen Stand, frühere Stände und Ablaufschritte, Dubletten bleiben`() {
        val node =
            tree(
                "id: x\nbasedOn: [F-A-1]\nprevious:\n  - {validFrom: 2020-01-01, basedOn: [F-B-1, F-A-1]}\nsteps:\n  - {n: 1, basedOn: [F-C-1]}\n",
            )
        assertEquals(listOf("F-A-1", "F-B-1", "F-A-1", "F-C-1"), EntryFields.basedOnIds(node))
        assertEquals(emptyList(), EntryFields.basedOnIds(tree("id: y")))
    }

    @Test
    fun `Baum und typisierter Ablauf liefern dieselben Fakten, auch bei previous, leeren Listen und Schritten ohne basedOn`() {
        val yaml =
            flowHead +
                "basedOn: [F-A-1, F-A-1]\n" +
                "steps:\n" +
                "  - {n: 1, from: a, to: b, via: v, message: m, basedOn: [F-C-1]}\n" +
                "  - {n: 2, from: b, to: a, via: v, message: m, basedOn: []}\n" +
                "previous:\n" +
                "  - {validFrom: 2025-01-01, validUntil: 2025-12-31, status: plausibel, basedOn: [F-B-1]}\n" +
                "  - {validFrom: 2024-01-01, validUntil: 2024-12-31, status: plausibel, basedOn: []}\n"
        val flow = CatalogLoader.yaml.readValue<Flow>(yaml)
        assertEquals(listOf("F-A-1", "F-A-1", "F-B-1", "F-C-1"), EntryFields.basedOnIds(flow).sorted())
        assertEquals(EntryFields.basedOnIds(tree(yaml)), EntryFields.basedOnIds(flow))
    }

    @Test
    fun `Baum und Modell liefern an den Referenz-Einträgen dieselben Fakten`() {
        val catalog = CatalogLoader.loadTree(data)
        val typed = (catalog.components + catalog.connections + catalog.flows + catalog.rules).associateBy { it.id }
        var compared = 0
        var withPrevious = 0
        Files.walk(data.resolve("model")).use { s ->
            s.filter { it.extension == "yaml" }.forEach { p ->
                val node = CatalogLoader.yaml.readTree(p.toFile())
                val entry = assertNotNull(typed[node.path("id").asText()], "Eintrag aus $p fehlt im typisierten Modell")
                assertEquals(EntryFields.basedOnIds(node), EntryFields.basedOnIds(entry), p.toString())
                if (entry.previous.any { it.basedOn.isNotEmpty() }) withPrevious++
                compared++
            }
        }
        assertTrue(compared >= 4, "zu wenige Einträge in $data verglichen: $compared")
        assertTrue(catalog.flows.any { f -> f.steps.any { it.basedOn.isNotEmpty() } }, "kein Ablauf mit basedOn in den Referenz-Einträgen")
        assertTrue(withPrevious >= 1, "kein Eintrag mit previous und basedOn in den Referenz-Einträgen")
    }

    @Test
    fun `lastChange type fehlt, ist null oder steht da`() {
        assertEquals("korrektur", EntryFields.lastChangeType(tree("lastChange: {type: korrektur, date: 2026-12-11}")))
        assertEquals("", EntryFields.lastChangeType(tree("id: x")))
        assertEquals("", EntryFields.lastChangeType(tree("lastChange: {type: ~}")))
        assertEquals("", EntryFields.lastChangeType(tree("lastChange: ~")))
        assertEquals("", EntryFields.lastChangeType(tree("lastChange: spec")))
    }
}
