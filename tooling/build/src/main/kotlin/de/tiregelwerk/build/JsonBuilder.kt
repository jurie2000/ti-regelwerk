package de.tiregelwerk.build

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import de.tiregelwerk.model.Catalog
import de.tiregelwerk.model.Entry
import de.tiregelwerk.model.Fact
import de.tiregelwerk.model.ModelEntry
import de.tiregelwerk.model.Repository
import de.tiregelwerk.model.Source
import java.nio.file.Files
import java.nio.file.Path

/** Eintragsart: Verzeichnisname unter `api/` und Bezeichnung (`kind`) in `index.json`, `entries.json`, `changes.json`. */
internal enum class Art(
    val dir: String,
    val kind: String,
) {
    SOURCES("sources", "source"),
    FACTS("facts", "fact"),
    COMPONENTS("components", "component"),
    CONNECTIONS("connections", "connection"),
    FLOWS("flows", "flow"),
    RULES("rules", "rule"),
}

internal class Item(
    val art: Art,
    val entry: Entry,
    val archived: Boolean,
) {
    /** Anzeigename für Verweise: Quelle `title`, Fakt `statement`, sonst `name` bzw. `summary`. */
    val label: String
        get() =
            when (entry) {
                is Source -> entry.title
                is Fact -> entry.statement
                is ModelEntry -> entry.name ?: entry.summary
            }
}

internal fun items(
    c: Catalog,
    archived: Boolean,
): List<Item> =
    listOf(
        Art.SOURCES to c.sources,
        Art.FACTS to c.facts,
        Art.COMPONENTS to c.components,
        Art.CONNECTIONS to c.connections,
        Art.FLOWS to c.flows,
        Art.RULES to c.rules,
    ).flatMap { (art, list) -> list.map { Item(art, it, archived) } }

/** Schreibt `index.json`, `api/<art>/<id>.json` und den Snapshot `entries.json` (Grundlage für `changes.json`). */
internal object JsonBuilder {
    val mapper: ObjectMapper =
        ObjectMapper()
            .registerKotlinModule()
            .registerModule(JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .enable(SerializationFeature.INDENT_OUTPUT)

    // Felder, deren Werte IDs sind und als { id, name } ausgeliefert werden.
    private val refKeys = setOf("basedOn", "subjects", "from", "to", "via", "source")

    fun write(
        file: Path,
        value: Any,
    ) {
        Files.createDirectories(file.parent)
        mapper.writeValue(file.toFile(), value)
    }

    fun statusOf(entry: Entry): String? =
        ((entry as? ModelEntry)?.status ?: (entry as? Fact)?.status)?.let { mapper.valueToTree<JsonNode>(it).asText() }

    fun build(
        repo: Repository,
        dir: Path,
    ) {
        val data = items(repo.data, false)
        val names = data.associate { it.entry.id to it.label }
        write(
            dir.resolve("index.json"),
            data.map {
                val summary = (it.entry as? ModelEntry)?.summary
                mapOf("id" to it.entry.id, "kind" to it.art.kind, "name" to it.label, "summary" to summary, "status" to statusOf(it.entry))
                    .filterValues { v -> v != null }
            },
        )
        data.forEach {
            val node = checkNotNull(clean(mapper.valueToTree(it.entry), names, null))
            write(dir.resolve("api").resolve(it.art.dir).resolve("${it.entry.id}.json"), node)
        }
        write(
            dir.resolve("entries.json"),
            // Archivdateien gleicher ID tragen frühere Stände eines Eintrags aus data/ (5.5).
            (data + items(repo.archive, true).filter { a -> data.none { it.entry.id == a.entry.id } }.distinctBy { it.entry.id }).map {
                mapOf(
                    "id" to it.entry.id,
                    "kind" to it.art.kind,
                    "revision" to it.entry.revision,
                    "change" to mapper.valueToTree<JsonNode>(it.entry.lastChange.type).asText(),
                    "status" to statusOf(it.entry),
                    "archived" to true.takeIf { _ -> it.archived },
                ).filterValues { v -> v != null }
            },
        )
    }

    private fun ref(
        id: String,
        names: Map<String, String>,
    ): ObjectNode = mapper.createObjectNode().put("id", id).put("name", names[id] ?: id)

    /** Entfernt `null`, leere Listen und Objekte und löst Verweise auf. */
    private fun clean(
        n: JsonNode,
        names: Map<String, String>,
        key: String?,
    ): JsonNode? =
        when {
            n.isNull -> null
            n.isObject && key in setOf("a", "b") && n.has("component") -> ref(n["component"].asText(), names)
            n.isObject ->
                mapper
                    .createObjectNode()
                    .also { o ->
                        n.properties().forEach { (k, v) -> clean(v, names, k)?.let { o.set<JsonNode>(k, it) } }
                    }.takeIf { it.size() > 0 }
            n.isArray ->
                mapper
                    .createArrayNode()
                    .also { a -> n.forEach { v -> clean(v, names, key)?.let { a.add(it) } } }
                    .takeIf { it.size() > 0 }
            n.isTextual && key in refKeys -> ref(n.asText(), names)
            else -> n
        }
}
