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
    fun `server registers the five tools with short descriptions without network`() {
        val tools = buildServer(Tools(none)).tools
        assertEquals(setOf("search", "get", "get_flow", "neighbors", "changes_since"), tools.keys)
        tools.values.forEach {
            val d = it.tool.description!!
            assertTrue(d.count { c -> c == '.' } <= 2, "höchstens 2 Sätze: $d")
        }
    }

    @Test
    fun `version comparison is numeric`() {
        assertTrue(Tools.cmp("2026.10.0", "2026.9.0") > 0)
        assertEquals(0, Tools.cmp("2026.12", "2026.12.0"))
    }
}
