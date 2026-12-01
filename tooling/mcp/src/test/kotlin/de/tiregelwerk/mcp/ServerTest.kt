package de.tiregelwerk.mcp

import java.sql.Connection
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ServerTest {
    private val none =
        object : Source {
            override val version = "1"
            override val date: LocalDate = LocalDate.parse("2026-12-01")

            override fun main(): Connection = error("unused")

            override fun archive(): Connection? = null

            override fun versions() = emptyList<String>()

            override fun changes(version: String): String? = null
        }

    @Test
    fun `server registers the six tools with short descriptions without network`() {
        val tools = buildServer(Tools(none)).tools
        assertEquals(setOf("search", "sources", "get", "get_flow", "neighbors", "changes_since"), tools.keys)
        // Die Beschreibungen gehen bei jedem Aufruf ins Token-Budget des MCP-Clients.
        tools.forEach { (name, t) ->
            assertTrue(
                t.tool.description
                    .orEmpty()
                    .length in 1..200,
                "$name: ${t.tool.description}",
            )
        }
    }

    @Test
    fun `sources tool declares optional at, limit and page`() {
        val schema =
            buildServer(Tools(none))
                .tools
                .getValue("sources")
                .tool.inputSchema
        assertEquals(setOf("at", "limit", "page"), schema.properties?.keys)
        assertTrue(schema.required.orEmpty().isEmpty())
    }

    @Test
    fun `version comparison is numeric`() {
        assertTrue(Tools.cmp("2026.10.0", "2026.9.0") > 0)
        assertEquals(0, Tools.cmp("2026.12", "2026.12.0"))
    }
}
