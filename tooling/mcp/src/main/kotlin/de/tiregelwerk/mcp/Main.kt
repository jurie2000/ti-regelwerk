package de.tiregelwerk.mcp

import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.server.StdioServerTransport
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Path

private const val DEFAULT_BASE = "https://jurie2000.github.io/ti-regelwerk/"

private fun schema(
    vararg props: Pair<String, String>,
    required: List<String>,
) = ToolSchema(
    properties =
        buildJsonObject {
            props.forEach { (k, d) ->
                put(
                    k,
                    buildJsonObject {
                        put("type", JsonPrimitive(if (k in setOf("limit", "page")) "integer" else "string"))
                        put("description", JsonPrimitive(d))
                    },
                )
            }
        },
    required = required,
)

/** Dünne SDK-Anbindung: registriert die sechs Tools und reicht Argumente an [Tools] weiter. */
fun buildServer(tools: Tools): Server {
    val server =
        Server(
            Implementation("ti-regelwerk", "1.0.0"),
            ServerOptions(ServerCapabilities(tools = ServerCapabilities.Tools(listChanged = false))),
        )
    val at = "at" to "Stichtag JJJJ-MM-TT (Standard: heute)."

    fun tool(
        name: String,
        description: String,
        schema: ToolSchema,
        run: (JsonObject) -> String,
    ) = server.addTool(name, description, schema) { req ->
        val args = req.params.arguments ?: JsonObject(emptyMap())
        runCatching {
            run(args)
        }.fold(
            { CallToolResult(listOf(TextContent(it))) },
            { CallToolResult(listOf(TextContent("Fehler: ${it.message}")), isError = true) },
        )
    }

    fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull

    fun JsonObject.i(
        k: String,
        d: Int,
    ) = this[k]?.jsonPrimitive?.intOrNull ?: d
    tool(
        "search",
        "Volltextsuche über Komponenten, Verbindungen, Abläufe, Regeln, Fakten und Quellen. Liefert id, kind, name und summary.",
        schema(
            "query" to "Suchbegriffe.",
            "kind" to "Optional: component, connection, flow, rule, fact, source oder ein Modell-kind.",
            at,
            "limit" to "Treffer je Seite (Standard 10).",
            "page" to "Seite (Standard 1).",
            required = listOf("query"),
        ),
    ) {
        tools.search(it.s("query")!!, it.s("kind"), it.s("at"), it.i("limit", Tools.SEARCH_LIMIT), it.i("page", 1))
    }
    tool(
        "sources",
        "Listet alle erfassten Quellen mit id, Titel, Version und Abrufdatum, ohne Suchbegriff. Zeigt, was das Regelwerk überhaupt abdeckt.",
        schema(at, "limit" to "Quellen je Seite (Standard 20).", "page" to "Seite (Standard 1).", required = emptyList()),
    ) {
        tools.sources(it.s("at"), it.i("limit", Tools.SOURCES_LIMIT), it.i("page", 1))
    }
    tool(
        "get",
        "Liefert einen Eintrag kompakt zum Stichtag. include: facts, sources, history, description (kommagetrennt).",
        schema(
            "id" to "ID des Eintrags.",
            at,
            "include" to "Optional: facts, sources, history, description.",
            required = listOf("id"),
        ),
    ) {
        tools.get(
            it.s("id")!!,
            it.s("at"),
            it
                .s("include")
                ?.split(',')
                ?.map { x -> x.trim() }
                .orEmpty(),
        )
    }
    tool("get_flow", "Liefert einen Ablauf mit aufgelösten Schritten.", schema("id" to "ID des Ablaufs.", at, required = listOf("id"))) {
        tools.getFlow(it.s("id")!!, it.s("at"))
    }
    tool(
        "neighbors",
        "Liefert die erlaubten Verbindungen und die Regeln einer Komponente.",
        schema(
            "id" to "ID der Komponente.",
            at,
            "page" to "Seite (Standard 1).",
            required = listOf("id"),
        ),
    ) {
        tools.neighbors(it.s("id")!!, it.s("at"), it.i("page", 1))
    }
    tool(
        "changes_since",
        "Liefert alle Änderungen (neu, spec, korrektur, entfallen, archiviert) in Versionen nach der angegebenen, mit note.",
        schema(
            "version" to "Bisher bekannte Version.",
            "page" to "Seite (Standard 1).",
            required = listOf("version"),
        ),
    ) {
        tools.changesSince(it.s("version")!!, it.i("page", 1))
    }
    return server
}

fun main(args: Array<String>) {
    fun opt(n: String) = args.indexOf(n).takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
    val data = opt("--data")
    val base = opt("--base-url") ?: System.getenv("TI_REGELWERK_BASE_URL") ?: DEFAULT_BASE
    val cache = Path.of(System.getenv("TI_REGELWERK_CACHE") ?: (System.getProperty("user.home") + "/.cache/ti-regelwerk"))
    val source = if (data != null) localSource(Path.of(data)) else Remote(base, cache).source(opt("--version"))
    val server = buildServer(Tools(source))
    runBlocking {
        val done = CompletableDeferred<Unit>()
        val session = server.createSession(StdioServerTransport(System.`in`.asSource().buffered(), System.out.asSink().buffered()))
        session.onClose { done.complete(Unit) }
        done.await()
    }
}
