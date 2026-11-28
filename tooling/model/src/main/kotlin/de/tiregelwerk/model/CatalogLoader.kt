package de.tiregelwerk.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.readValue
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries

object CatalogLoader {
    val yaml: ObjectMapper =
        ObjectMapper(YAMLFactory())
            .registerKotlinModule()
            .registerModule(JavaTimeModule())
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)

    /** Lädt `data/` und, falls vorhanden, `archive/` getrennt aus [root]. */
    fun load(root: Path): Repository =
        Repository(
            data = loadTree(root.resolve("data")),
            archive = loadArchive(root.resolve("archive")),
        )

    /** Lädt einen Baum mit `meta.yaml`, `sources/`, `facts/` und `model/…`. */
    fun loadTree(dir: Path): Catalog =
        Catalog(
            meta = dir.resolve("meta.yaml").takeIf { it.exists() }?.let { yaml.readValue<Meta>(it.toFile()) },
            sources = entries(dir.resolve("sources")),
            facts = yamlFiles(dir.resolve("facts")).flatMap { yaml.readValue<List<Fact>>(it.toFile()) },
            components = entries(dir.resolve("model/components")),
            connections = entries(dir.resolve("model/connections")),
            flows = entries(dir.resolve("model/flows")),
            rules = entries(dir.resolve("model/rules")),
        )

    /** `archive/<jahr>/…` wird zu einem Katalog zusammengeführt. */
    private fun loadArchive(dir: Path): Catalog {
        if (!dir.isDirectory()) return Catalog()
        val years =
            dir
                .listDirectoryEntries()
                .filter { it.isDirectory() }
                .sorted()
                .map { loadTree(it) }
        return Catalog(
            sources = years.flatMap { it.sources },
            facts = years.flatMap { it.facts },
            components = years.flatMap { it.components },
            connections = years.flatMap { it.connections },
            flows = years.flatMap { it.flows },
            rules = years.flatMap { it.rules },
        )
    }

    private inline fun <reified T> entries(dir: Path): List<T> = yamlFiles(dir).map { yaml.readValue<T>(it.toFile()) }

    private fun yamlFiles(dir: Path): List<Path> =
        if (dir.isDirectory()) Files.list(dir).use { s -> s.filter { it.extension == "yaml" }.sorted().toList() } else emptyList()
}
