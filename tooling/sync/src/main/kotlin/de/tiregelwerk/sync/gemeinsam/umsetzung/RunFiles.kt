package de.tiregelwerk.sync.gemeinsam.umsetzung

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.JsonMappingException
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import java.io.IOException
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

    /** Der fertige Auftrag aus `klaeren` im Lauf (`runs/<id>/auftrag.yaml`). */
    const val AUFTRAG = "auftrag.yaml"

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

    /** Nicht leere Texte der Liste unter [key]; leer, wenn sie fehlt. */
    fun JsonNode?.texts(key: String): List<String> = list(key).map { it.asText() }.filter { it.isNotBlank() }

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

    fun auftrag(file: Path): JsonNode = reading(AUFTRAG) { yaml.readTree(file.toFile()) }

    /** `mode` aus dem Inhalt des Auftrags ([AUFTRAG]). */
    fun mode(auftrag: JsonNode): String {
        val mode = auftrag["mode"]?.asText()
        return requireNotNull(mode?.takeIf { it in MODES }) { "$AUFTRAG: mode muss neu, spec oder korrektur sein (ist: $mode)" }
    }

    /**
     * Führt [read] aus und meldet defekte Inhalte als Eingabefehler mit [name] und Feld, ohne den Wert zu wiederholen.
     */
    fun <T> reading(
        name: String,
        read: () -> T,
    ): T =
        try {
            read()
        } catch (e: JsonProcessingException) {
            throw invalid(name, e, e)
        } catch (e: IllegalArgumentException) {
            throw invalid(name, e.cause, e)
        }

    private fun invalid(
        name: String,
        detail: Throwable?,
        cause: Exception,
    ): IllegalArgumentException {
        val field = (detail as? JsonMappingException)?.path?.mapNotNull { it.fieldName }?.joinToString(".")
        val where = if (field.isNullOrEmpty()) "" else ", Feld $field"
        return IllegalArgumentException("$name: nicht lesbar$where (fehlt oder falscher Typ)", cause)
    }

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

/** Führt [block] aus; Lese- und Parsefehler nennen [file]. */
internal fun <T> reading(
    file: Path,
    block: () -> T,
): T =
    try {
        block()
    } catch (e: IOException) {
        throw IOException("$file nicht lesbar: ${e.describe()}", e)
    }
