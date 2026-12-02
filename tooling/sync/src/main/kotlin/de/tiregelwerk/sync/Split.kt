package de.tiregelwerk.sync

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import java.nio.file.Files
import java.nio.file.Path

/**
 * `split`: legt aus einem Lauf einen neuen Lauf an, der nur die genannten Quellen enthält. Der alte Lauf bleibt
 * unverändert; zum Teilen wird der Befehl je Teil einmal aufgerufen. Kandidaten- und Fakt-IDs bleiben gleich.
 * Nicht übernommen: Laufstatus, `coverage-result.yaml`, `proposal.md`, Berichte und `data/`.
 */
object Split {
    private val SOURCE_ID = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,63}")

    /** Liefert die Zahl der übernommenen Kandidaten. */
    fun run(
        root: Path,
        runId: String,
        target: String,
        sources: Set<String>,
    ): Int {
        val from = RunFiles.runDir(root, runId)
        val to = RunFiles.runDir(root, target)
        require(Files.isDirectory(from)) { "Lauf $runId fehlt" }
        require(Files.notExists(to)) { "Lauf $target gibt es schon" }
        require(sources.isNotEmpty() && sources.all { SOURCE_ID.matches(it) }) { "Ungültige Quellen-ID in: ${sources.joinToString()}" }
        val scope = tree(from, "scope.yaml")
        val known =
            (scope?.get("sources")?.map { it["id"].asText() }.orEmpty()) +
                (tree(from, "candidates.yaml")?.let { list(it, "candidates") }?.map { it["source"]?.asText().orEmpty() }.orEmpty())
        require(known.toSet().containsAll(sources)) { "Quelle nicht im Lauf $runId: ${(sources - known.toSet()).joinToString()}" }

        val tmp = Files.createTempDirectory(from.parent, "split")
        try {
            val count = Part(from, tmp, sources).write()
            Files.move(tmp, to)
            return count
        } finally {
            tmp.toFile().deleteRecursively()
        }
    }

    private fun tree(
        dir: Path,
        name: String,
    ): JsonNode? = dir.resolve(name).takeIf { Files.exists(it) }?.let { RunFiles.yaml.readTree(it.toFile()) }

    private fun list(
        tree: JsonNode,
        key: String,
    ): List<JsonNode> = (if (tree.isArray) tree else tree[key])?.toList().orEmpty()

    private class Part(
        private val from: Path,
        private val to: Path,
        private val sources: Set<String>,
    ) {
        private fun JsonNode.str(key: String) = this[key]?.asText().orEmpty()

        fun write(): Int {
            listOf("triage.yaml", "catalog.yaml").filter { Files.exists(from.resolve(it)) }.forEach {
                Files.copy(from.resolve(it), to.resolve(it))
            }
            sources.map { "text/$it" }.filter { Files.isDirectory(from.resolve(it)) }.forEach {
                Files.createDirectories(to.resolve("text"))
                from.resolve(it).toFile().copyRecursively(to.resolve(it).toFile())
            }
            val candidates =
                tree(from, "candidates.yaml")
                    ?.let { list(it, "candidates") }
                    .orEmpty()
            val ids = candidates.filter { it.str("source") in sources }.map { it.str("id") }.toSet()
            filter("candidates.yaml", "candidates") { it.str("source") in sources }
            filter("verified.yaml", "verified") { it.str("candidate") in ids }
            filter("located.yaml", "results") { it.str("candidate") in ids }
            filter("sources.yaml", "sources") { it.str("id") in sources }
            filter("fact-ids.yaml", "ids") { it.str("source") in sources }
            filter("fact-ids.yaml", "prefixes") { it.str("source") in sources }
            filter("scope.yaml", "sources") { it.str("id") in sources }
            filter("scope.yaml", "newSources") { it.asText() in sources }
            filter("selection.yaml", "selected") { s -> sources.any { "/$it/" in s.str("url") } }
            filter("coverage.yaml", "read") { it.str("source") in sources }
            val requirements =
                sources
                    .flatMap { tree(from, "text/$it/requirements.yaml")?.let { t -> list(t, "requirements") }.orEmpty() }
                    .map { it.str("id") }
                    .toSet()
            filter("coverage.yaml", "rejected") { it.str("id") in requirements }
            return ids.size
        }

        /**
         * Behält in der Liste [key] der Datei [name] nur [keep]; liest den schon gefilterten Stand, falls es ihn gibt.
         * Bei `fact-ids.yaml` ist `prefixes` eine Map je Quelle, samt `proposedPrefixes`.
         */
        private fun filter(
            name: String,
            key: String,
            keep: (JsonNode) -> Boolean,
        ) {
            val tree = tree(to, name) ?: tree(from, name) ?: return
            when {
                key == "prefixes" ->
                    listOf("prefixes", "proposedPrefixes").forEach { (tree[it] as? ObjectNode)?.retain(sources) }
                tree is ArrayNode -> tree.removeAll { !keep(it) }
                else -> (tree[key] as? ArrayNode)?.removeAll { !keep(it) }
            }
            RunFiles.writeYaml(to.resolve(name), tree)
        }

        private fun ArrayNode.removeAll(drop: (JsonNode) -> Boolean) {
            val rest = toList().filterNot(drop)
            removeAll()
            addAll(rest)
        }
    }
}
