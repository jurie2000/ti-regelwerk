package de.tiregelwerk.sync.ablauf.umsetzung

import com.fasterxml.jackson.core.JacksonException
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import de.tiregelwerk.sync.discover.pruefung.SELECTION_REVIEW
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.listAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.io.path.visitFileTree

/**
 * `split`: legt aus einem Lauf einen neuen Lauf an, der nur die genannten Quellen enthält. Der alte Lauf bleibt
 * unverändert; zum Teilen wird der Befehl je Teil einmal aufgerufen. Kandidaten- und Fakt-IDs bleiben gleich.
 * Nicht übernommen: Laufstatus, `coverage-result.yaml`, `proposal.md`, Berichte und `data/`. Symlinks im Lauf und
 * Dateien mit unerwartetem Aufbau sind Fehler; dann entsteht kein neuer Lauf.
 */
object Split {
    /** Grund in `excluded` für Quellen, die ein anderer Teil-Lauf behält. */
    internal const val OTHER_PART = "Gehört zu einem anderen Teil-Lauf."

    /** Liefert die Zahl der übernommenen Kandidaten. */
    @OptIn(ExperimentalPathApi::class)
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
        requireKnownSources(from, runId, sources)

        val tmp = Files.createTempDirectory(from.parent, "split")
        try {
            val count = PartialRunWriter(from, tmp, sources).write()
            Files.move(tmp, to)
            return count
        } finally {
            tmp.deleteRecursively()
        }
    }

    private fun requireKnownSources(
        from: Path,
        runId: String,
        sources: Set<String>,
    ) {
        require(sources.isNotEmpty() && sources.all { RunFiles.SOURCE_ID.matches(it) }) {
            "Ungültige Quellen-ID in: ${sources.joinToString()}"
        }
        val unknown = sources - knownSources(from)
        require(unknown.isEmpty()) { "Quelle nicht im Lauf $runId: ${unknown.joinToString()}" }
    }

    private fun knownSources(from: Path): Set<String> {
        val scoped =
            tree(from, "scope.yaml").list("sources").map {
                requireNotNull(it.str("id")) { "scope.yaml: Eintrag unter sources ohne id" }
            }
        val cited = tree(from, "candidates.yaml").listAt("candidates").orEmpty().mapNotNull { it.str("source") }
        return (scoped + cited).toSet()
    }

    private fun requireNoSymlink(path: Path) {
        require(!Files.isSymbolicLink(path)) { "Symlink im Lauf nicht erlaubt: ${path.fileName}" }
    }

    /** Inhalt von [name] unter [dir]; `null`, wenn die Datei fehlt. */
    private fun tree(
        dir: Path,
        name: String,
    ): JsonNode? {
        val file = dir.resolve(name)
        requireNoSymlink(file)
        if (!Files.exists(file)) return null
        return try {
            RunFiles.yaml.readTree(file.toFile())
        } catch (e: JacksonException) {
            throw IllegalArgumentException("$name: kein gültiges YAML (Zeile ${e.location?.lineNr})", e)
        }
    }

    private class PartialRunWriter(
        private val from: Path,
        private val to: Path,
        private val sources: Set<String>,
    ) {
        private val candidates by lazy {
            tree(from, "candidates.yaml").listAt("candidates").orEmpty().filter { it.str("source") in sources }
        }
        private val candidateIds by lazy { candidates.mapNotNull { it.str("id") }.toSet() }

        fun write(): Int {
            copyUnchanged()
            filterCandidateFiles()
            filterSourceFiles()
            filterCoverage()
            return candidateIds.size
        }

        private fun copyUnchanged() {
            // Die Lücken bleiben im Teil-Lauf entschieden, weil filterSelection fremde Quellen nach excluded verschiebt.
            listOf(RunFiles.AUFTRAG, "catalog.yaml", SELECTION_REVIEW).forEach { copyFile(from.resolve(it), to.resolve(it)) }
            requireNoSymlink(from.resolve("text"))
            sources.forEach { copyTree("text/$it") }
        }

        private fun copyTree(relative: String) {
            val source = from.resolve(relative)
            requireNoSymlink(source)
            if (!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) return
            source.visitFileTree {
                onVisitFile { file, _ ->
                    copyFile(file, to.resolve(from.relativize(file).toString()))
                    FileVisitResult.CONTINUE
                }
            }
        }

        private fun copyFile(
            source: Path,
            target: Path,
        ) {
            requireNoSymlink(source)
            if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) return
            Files.createDirectories(target.parent)
            Files.copy(source, target, LinkOption.NOFOLLOW_LINKS)
        }

        private fun filterCandidateFiles() {
            filter("candidates.yaml", "candidates", rootList = true) { it.str("source") in sources }
            filter("verified.yaml", "verified", rootList = true) { it.str("candidate") in candidateIds }
            filter("located.yaml", "results", rootList = true) { it.str("candidate") in candidateIds }
            filter("fact-ids.yaml", "ids") { it.str("source") in sources }
            retainPrefixes()
        }

        private fun filterSourceFiles() {
            filter("sources.yaml", "sources") { it.str("id") in sources }
            filter("scope.yaml", "sources") { it.str("id") in sources }
            filter("scope.yaml", "newSources", optional = true) { it.asText() in sources }
            filterSelection()
        }

        private fun filterCoverage() {
            val requirements =
                sources
                    .flatMap { tree(from, "text/$it/requirements.yaml").listAt("requirements").orEmpty() }
                    .mapNotNull { it.str("id") }
                    .toSet()
            filter("coverage.yaml", "read") { it.str("source") in sources }
            filter("coverage.yaml", "rejected", optional = true) { it.str("id") in requirements }
            filter("coverage.yaml", "rejectedText", optional = true) { it.str("source") in sources }
        }

        /** Schon gefilterter Stand, falls es ihn gibt, sonst der alte. */
        private fun current(name: String): JsonNode? = tree(to, name) ?: tree(from, name)

        /**
         * Behält in der Liste [key] der Datei [name] nur [keep]. Fehlt die Datei, ist nichts zu tun. Mit [rootList] darf
         * die ganze Datei die Liste sein, mit [optional] darf der Schlüssel fehlen.
         */
        private fun filter(
            name: String,
            key: String,
            rootList: Boolean = false,
            optional: Boolean = false,
            keep: (JsonNode) -> Boolean,
        ) {
            val tree = current(name) ?: return
            val list = if (rootList && tree.isArray) tree else tree.get(key)
            if (optional && tree.isObject && (list == null || list.isNull)) return
            require(list is ArrayNode) { "$name: Liste `$key` fehlt oder ist keine Liste" }
            list.dropIf { !keep(it) }
            RunFiles.writeYaml(to.resolve(name), tree)
        }

        /**
         * Gewählte Quellen anderer Teil-Läufe wandern nach `excluded`, damit `check --step discover` (über `scope`) die
         * Treffer des Katalogs weiter als entschieden sieht.
         */
        private fun filterSelection() {
            val tree = current("selection.yaml") ?: return
            val selected = tree.get("selected")
            require(tree is ObjectNode && selected is ArrayNode) { "selection.yaml: Liste `selected` fehlt oder ist keine Liste" }
            val (own, other) = selected.partition { s -> sources.any { "/$it/" in s.str("url").orEmpty() } }
            selected.removeAll()
            selected.addAll(own)
            if (other.isNotEmpty()) {
                val excluded = tree.get("excluded") as? ArrayNode ?: tree.putArray("excluded")
                other.forEach { excluded.addObject().put("url", it.str("url")).put("reason", OTHER_PART) }
            }
            RunFiles.writeYaml(to.resolve("selection.yaml"), tree)
        }

        /** `prefixes` und `proposedPrefixes` in `fact-ids.yaml` sind Maps je Quelle. */
        private fun retainPrefixes() {
            val tree = current("fact-ids.yaml") ?: return
            listOf("prefixes", "proposedPrefixes").filter { tree.hasNonNull(it) }.forEach {
                val map = tree[it]
                require(map is ObjectNode) { "fact-ids.yaml: `$it` ist keine Zuordnung je Quelle" }
                map.retain(sources)
            }
            RunFiles.writeYaml(to.resolve("fact-ids.yaml"), tree)
        }

        private fun ArrayNode.dropIf(drop: (JsonNode) -> Boolean) {
            val rest = toList().filterNot(drop)
            removeAll()
            addAll(rest)
        }
    }
}
