package de.tiregelwerk.validate

import com.fasterxml.jackson.databind.JsonNode
import com.networknt.schema.JsonSchemaFactory
import com.networknt.schema.SpecVersion
import de.tiregelwerk.model.CatalogLoader
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.relativeTo

/** Befundlisten `review/<pr>.yaml` (Skill `review-ablauf`): Schema `review.json` und die Bezüge, die das Schema nicht ausdrückt. */
object Review {
    private val sichten =
        mapOf(
            "code" to setOf("tests", "performance", "clean-code", "sicherheit", "architektur", "observability"),
            "daten" to setOf("belege", "einheitlichkeit", "vollstaendigkeit", "aenderungsart", "llm"),
        )
    private val arten = mapOf("code" to setOf("tooling", "regeln"), "daten" to setOf("spec", "korrektur", "neu", "archiv"))

    fun check(
        root: Path,
        schemaDir: Path = root.resolve("schema"),
    ): List<Finding> {
        val dir = root.resolve("review")
        if (!dir.isDirectory()) return emptyList()
        val schema =
            JsonSchemaFactory
                .getInstance(
                    SpecVersion.VersionFlag.V202012,
                ).getSchema(Files.readString(schemaDir.resolve("review.json")))
        val files = Files.list(dir).use { s -> s.filter { it.extension == "yaml" }.sorted().toList() }
        return files.flatMap { file ->
            val name = file.relativeTo(root).toString()
            val node =
                try {
                    CatalogLoader.yaml.readTree(file.toFile())
                } catch (e: Exception) {
                    return@flatMap listOf(Finding(name, "$", "nicht lesbar: ${e.message?.lineSequence()?.first()}"))
                }
            val problems = schema.validate(node)
            if (problems.isEmpty()) {
                relations(name, file.nameWithoutExtension, node)
            } else {
                problems.map {
                    Finding(name, it.instanceLocation.toString(), it.message)
                }
            }
        }
    }

    private fun relations(
        name: String,
        base: String,
        node: JsonNode,
    ): List<Finding> {
        val out = mutableListOf<Finding>()

        fun err(
            field: String,
            msg: String,
        ) = out.add(Finding(name, field, msg))

        val typ = node["typ"].asText()
        if (node["pr"].asText() != base) err("pr", "passt nicht zum Dateinamen $base.yaml")
        if (node["art"].asText() !in
            arten.getValue(typ)
        ) {
            err("art", "'${node["art"].asText()}' passt nicht zu typ $typ (${arten.getValue(typ).joinToString()})")
        }

        val given = node["sichten"].map { it["sicht"].asText() }
        given
            .groupingBy { it }
            .eachCount()
            .filterValues { it > 1 }
            .keys
            .forEach { err("sichten", "Sicht $it doppelt") }
        (sichten.getValue(typ) - given.toSet()).forEach { err("sichten", "Sicht $it fehlt; jede Sicht von typ $typ beantworten") }
        (given.toSet() - sichten.getValue(typ)).forEach { err("sichten", "Sicht $it gehört nicht zu typ $typ") }
        node["sichten"]
            .filter { it["ergebnis"].asText() == "nicht-betroffen" && it["grund"] == null }
            .forEach { err("sichten", "Sicht ${it["sicht"].asText()} ist nicht-betroffen ohne grund") }
        val checked = node["sichten"].filter { it["ergebnis"].asText() == "geprueft" }.map { it["sicht"].asText() }.toSet()

        val ids = node["befunde"].map { it["id"].asText() }
        ids
            .groupingBy { it }
            .eachCount()
            .filterValues { it > 1 }
            .keys
            .forEach { err("befunde", "ID $it doppelt") }
        for (b in node["befunde"]) {
            val field = "befunde[${b["id"].asText()}]"
            val sicht = b["sicht"].asText()
            if (sicht !in checked) err("$field.sicht", "Sicht $sicht ist nicht als geprueft beantwortet")
            val status = b["status"].asText()
            val proof = b["nachweis"].takeUnless { it.isNull }?.asText().orEmpty()
            if (status == "offen" && proof.isNotEmpty()) err("$field.nachweis", "Status offen, aber Nachweis gesetzt")
            if (status != "offen" &&
                proof.isBlank()
            ) {
                err("$field.nachweis", "Status $status braucht einen Nachweis (Commit, Datei oder Beleg)")
            }
        }
        return out
    }
}
