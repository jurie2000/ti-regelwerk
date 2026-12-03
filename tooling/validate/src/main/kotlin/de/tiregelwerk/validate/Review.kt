package de.tiregelwerk.validate

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.networknt.schema.JsonSchema
import com.networknt.schema.JsonSchemaFactory
import com.networknt.schema.SpecVersion
import de.tiregelwerk.model.CatalogLoader
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.relativeTo

/** Befundlisten `review/<pr>.yaml` (Skill `review-ablauf`): Schema `review.json` und die Bezüge, die das Schema nicht ausdrückt. */
object Review {
    private val fileName = Regex("^[0-9]+\\.yaml$")

    fun check(
        root: Path,
        schemaDir: Path = root.resolve("schema"),
    ): List<Finding> {
        val dir = root.resolve("review")
        if (!dir.isDirectory()) return emptyList()
        val schema = loadSchema(schemaDir)
        val facts = knownFactIds(root)
        return entries(dir).flatMap { checkFile(it.relativeTo(root).toString(), it, schema, facts) }
    }

    private const val FINDINGS = "befunde"
    private val FACT_ID_PATTERN = Regex("""\bF-[A-Z0-9]{2,8}-\d+\b""")
    private val head = listOf("pr", "typ", "art", "sichten")
    private val fixFields = listOf("status", "nachweis")

    /** Die Befunde einer Befundliste. */
    fun findings(list: JsonNode): JsonNode = list[FINDINGS]

    /** Anzahl der Befunde mit Status `offen`. */
    fun openCount(list: JsonNode): Int = findings(list).count { it["status"].asText() == "offen" }

    /**
     * Was sich seit [before] (Review-Commit) außer `status` und `nachweis` geändert hat (`rules/abnahme.md`, Zeile 2):
     * Kopffelder und `sichten` mit ihrem Namen, danach die IDs der Befunde, die hinzugekommen, entfallen oder geändert
     * sind. Beide Listen sind schemagültig.
     */
    fun changes(
        before: JsonNode,
        after: JsonNode,
    ): List<String> {
        fun findingsWithoutFixFields(list: JsonNode) =
            findings(list).associate { b -> b["id"].asText() to b.deepCopy<ObjectNode>().apply { remove(fixFields) } }
        val old = findingsWithoutFixFields(before)
        val new = findingsWithoutFixFields(after)
        return head.filter { before[it] != after[it] } + (old.keys + new.keys).filter { old[it] != new[it] }.sorted()
    }

    private fun loadSchema(schemaDir: Path): JsonSchema =
        JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(Files.readString(schemaDir.resolve("review.json")))

    /**
     * Fakt-IDs in `data/facts/`; `null` ohne dieses Verzeichnis oder wenn eine Datei unlesbar ist (dann keine Prüfung,
     * den Lesefehler meldet der Validator).
     */
    private fun knownFactIds(root: Path): Set<String>? {
        val dir = root.resolve("data/facts")
        if (!dir.isDirectory()) return null
        val perFile =
            entries(dir)
                .filter { it.name.endsWith(".yaml") }
                .map { f -> runCatching { CatalogLoader.yaml.readTree(f.toFile()).map { it.path("id").asText() } }.getOrNull() }
        if (perFile.any { it == null }) return null
        return perFile.filterNotNull().flatten().toSet()
    }

    private fun entries(dir: Path): List<Path> = Files.list(dir).use { s -> s.sorted().toList() }

    private fun checkFile(
        name: String,
        file: Path,
        schema: JsonSchema,
        facts: Set<String>?,
    ): List<Finding> {
        // review/ ist reine Ablage: alles außer regulären Dateien <pr>.yaml würde sonst unbemerkt nicht geprüft.
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !fileName.matches(file.name)) {
            return listOf(
                Finding(name, "$", "in review/ sind nur Dateien <pr>.yaml erlaubt (kein Symlink, kein Ordner, keine andere Endung)"),
            )
        }
        val node =
            try {
                CatalogLoader.yaml.readTree(file.toFile())
            } catch (e: Exception) {
                return listOf(unreadable(name, e))
            }
        if (node == null || node.isMissingNode || node.isNull) return listOf(Finding(name, "$", "leer"))
        val problems = schema.validate(node)
        if (problems.isNotEmpty()) return problems.map { Finding(name, it.instanceLocation.toString(), it.message) }
        return Relations(name, node)
            .apply {
                header(file.nameWithoutExtension)
                views()
                findings()
                checkFactIdsInOrt(facts)
            }.out
    }

    private enum class Typ(
        val sichten: Set<String>,
        val arten: Set<String>,
    ) {
        CODE(setOf("tests", "performance", "clean-code", "sicherheit", "architektur", "observability"), setOf("tooling", "regeln")),
        DATEN(setOf("belege", "einheitlichkeit", "vollstaendigkeit", "aenderungsart", "llm"), setOf("spec", "korrektur", "neu", "archiv")),
    }

    /** Prüft eine schemagültige Befundliste; Meldungen sammeln sich in [out]. */
    private class Relations(
        val name: String,
        val node: JsonNode,
    ) {
        val out = mutableListOf<Finding>()
        private val typ = Typ.valueOf(node["typ"].asText().uppercase())
        private val typName = typ.name.lowercase()

        private fun err(
            field: String,
            msg: String,
        ) = out.add(Finding(name, field, msg))

        fun header(base: String) {
            if (node["pr"].asText() != base) err("pr", "passt nicht zum Dateinamen $base.yaml")
            val art = node["art"].asText()
            if (art !in typ.arten) err("art", "'$art' passt nicht zu typ $typName (${typ.arten.joinToString()})")
        }

        fun views() {
            val given = node["sichten"].map { it["sicht"].asText() }
            duplicates(given).forEach { err("sichten", "Sicht $it doppelt") }
            (typ.sichten - given.toSet()).forEach { err("sichten", "Sicht $it fehlt; jede Sicht von typ $typName beantworten") }
            (given.toSet() - typ.sichten).forEach { err("sichten", "Sicht $it gehört nicht zu typ $typName") }
            node["sichten"]
                .filter { it["ergebnis"].asText() == "nicht-betroffen" && it["grund"] == null }
                .forEach { err("sichten", "Sicht ${it["sicht"].asText()} ist nicht-betroffen ohne grund") }
        }

        fun findings() {
            val checked = node["sichten"].filter { it["ergebnis"].asText() == "geprueft" }.map { it["sicht"].asText() }.toSet()
            duplicates(Review.findings(node).map { it["id"].asText() }).forEach { err("befunde", "ID $it doppelt") }
            for (b in Review.findings(node)) {
                val field = "befunde[${b["id"].asText()}]"
                val sicht = b["sicht"].asText()
                if (sicht !in checked) err("$field.sicht", "Sicht $sicht ist nicht als geprueft beantwortet")
                proof(b, "$field.nachweis")
            }
        }

        /**
         * Offene Befunde eines Daten-PRs nennen in `ort` nur vorhandene Fakt-IDs. Nach dem Fix darf ein Fakt fehlen,
         * und `befund` und `fix` dürfen fehlende Fakten nennen.
         */
        fun checkFactIdsInOrt(known: Set<String>?) {
            if (known == null || typ != Typ.DATEN || node["art"].asText() == "archiv") return
            for (b in Review.findings(node).filter { it["status"].asText() == "offen" }) {
                FACT_ID_PATTERN.findAll(b["ort"].asText()).map { it.value }.filter { it !in known }.forEach {
                    err("befunde[${b["id"].asText()}].ort", "Fakt $it gibt es nicht in data/facts/")
                }
            }
        }

        /** `offen` ohne, `behoben` und `widerlegt` mit Nachweis; nur Leerzeichen zählen als kein Nachweis. */
        private fun proof(
            finding: JsonNode,
            field: String,
        ) {
            val status = finding["status"].asText()
            val given = finding["nachweis"].textValue().orEmpty().isNotBlank()
            if (status == "offen" && given) err(field, "Status offen, aber Nachweis gesetzt")
            if (status != "offen" && !given) err(field, "Status $status braucht einen Nachweis (Commit, Datei oder Beleg)")
        }

        private fun duplicates(values: List<String>) =
            values
                .groupingBy { it }
                .eachCount()
                .filterValues { it > 1 }
                .keys
    }
}
