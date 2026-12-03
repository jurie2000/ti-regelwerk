package de.tiregelwerk.sync

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Gemeinsames Lesen und (atomares) Schreiben der YAML-Dateien unter `runs/<id>/`. */
internal object RunFiles {
    val yaml: ObjectMapper =
        ObjectMapper(
            YAMLFactory()
                .disable(
                    YAMLGenerator.Feature.WRITE_DOC_START_MARKER,
                ).enable(YAMLGenerator.Feature.MINIMIZE_QUOTES)
                .enable(YAMLGenerator.Feature.ALWAYS_QUOTE_NUMBERS_AS_STRINGS),
        ).registerKotlinModule().setSerializationInclusion(JsonInclude.Include.NON_NULL)

    val json: com.fasterxml.jackson.databind.ObjectMapper =
        com.fasterxml.jackson.databind
            .ObjectMapper()

    val SOURCE_ID = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,63}")

    /** Textwert des Felds [key]; `null`, wenn es fehlt oder `null` ist. */
    fun JsonNode?.str(key: String): String? = this?.get(key)?.takeIf { !it.isNull }?.asText()

    /** Liste unter [key]; leer, wenn sie fehlt. */
    fun JsonNode?.list(key: String): List<JsonNode> =
        this
            ?.get(key)
            ?.takeIf { it.isArray }
            ?.toList()
            .orEmpty()

    /** Liste als ganze Datei oder unter [key]; `null`, wenn es keine ist. */
    fun JsonNode?.listAt(key: String): List<JsonNode>? =
        (
            if (this?.isArray ==
                true
            ) {
                this
            } else {
                this?.get(key)
            }
        )?.takeIf { it.isArray }?.toList()

    private val RUN_ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")

    /** `<root>/runs/<runId>`; ungültige Lauf-IDs (Pfadanteile) sind ein Fehler. */
    fun runDir(
        root: Path,
        runId: String,
    ): Path {
        require(RUN_ID.matches(runId)) { "Ungültige Lauf-ID: $runId" }
        return root.resolve("runs/$runId")
    }

    fun writeYaml(
        file: Path,
        value: Any,
    ) {
        val tmp = Files.createTempFile(file.parent, file.fileName.toString(), ".tmp")
        try {
            yaml.writeValue(tmp.toFile(), value)
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }
}
