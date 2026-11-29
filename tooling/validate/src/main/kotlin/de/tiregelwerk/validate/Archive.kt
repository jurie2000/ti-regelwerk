package de.tiregelwerk.validate

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.relativeTo
import kotlin.system.exitProcess

/**
 * Verschiebt nach Abschnitt 5.5 Abgelaufenes von `data/` nach `archive/<jahr>/`.
 * Arbeitet auf YAML-Bäumen (Schlüsselreihenfolge bleibt), schreibt Dateien neu serialisiert:
 * Kommentare und Flow-Stil gehen verloren, `null`-Felder entfallen.
 */
object Archiver {
    private val yaml =
        ObjectMapper(
            YAMLFactory()
                .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
                .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES)
                .enable(YAMLGenerator.Feature.ALWAYS_QUOTE_NUMBERS_AS_STRINGS)
                .enable(YAMLGenerator.Feature.LITERAL_BLOCK_STYLE),
        )
    private val textKeys = listOf("name", "summary", "description", "aliases", "protocol")
    private val modelDirs = listOf("components", "connections", "flows", "rules")

    /** Plant (und schreibt, wenn nicht [dryRun]) die Verschiebungen; liefert eine Zeile je Verschiebung. */
    fun archive(
        root: Path,
        today: LocalDate,
        dryRun: Boolean,
    ): List<String> {
        val plan = Plan(root, today)
        plan.run()
        if (!dryRun) {
            plan.writes.forEach { (path, node) ->
                if (node == null) {
                    Files.deleteIfExists(path)
                } else {
                    Files.createDirectories(path.parent)
                    yaml.writeValue(path.toFile(), node)
                }
            }
        }
        return plan.lines
    }

    private class Model(
        val file: Path,
        val node: ObjectNode,
    ) {
        val id = node.text("id")!!
    }

    private class Plan(
        val root: Path,
        val today: LocalDate,
    ) {
        val lines = mutableListOf<String>()
        val writes = linkedMapOf<Path, JsonNode?>()
        private val data = root.resolve("data")
        private val archive = root.resolve("archive")
        private val months =
            data.resolve("meta.yaml").takeIf { it.exists() }?.let { yaml.readTree(it.toFile()).get("archiveAfterMonths")?.asLong() } ?: 24L
        private val newArchived = mutableListOf<JsonNode>()

        private fun expired(d: LocalDate?) = d != null && d.plusMonths(months).isBefore(today)

        private fun rel(p: Path) = p.relativeTo(root).toString()

        private fun read(p: Path): JsonNode? =
            if (writes.containsKey(p)) {
                writes[p]
            } else {
                p
                    .takeIf {
                        it.exists()
                    }?.let { yaml.readTree(it.toFile()) }
            }

        private fun put(
            from: Path,
            to: Path,
            what: String,
            node: JsonNode,
        ) {
            writes[to] = node.also { clean(it) }
            lines += "$what: ${rel(from)} -> ${rel(to)}"
        }

        private fun files(dir: Path): List<Path> =
            if (dir.isDirectory()) Files.list(dir).use { s -> s.filter { it.extension == "yaml" }.sorted().toList() } else emptyList()

        fun run() {
            val models =
                modelDirs.flatMap { d ->
                    files(data.resolve("model/$d")).map { Model(it, yaml.readTree(it.toFile()) as ObjectNode) }
                }
            val moving = wholeEntries(models)
            moving.forEach { moveEntry(it) }
            (models - moving.toSet()).forEach { moveStates(it) }
            val rest = (models - moving.toSet()).map { it.node }
            moveFacts(rest)
        }

        /** Entfallene, abgelaufene Einträge, auf die in `data/` kein verbleibender Eintrag mehr verweist. */
        private fun wholeEntries(models: List<Model>): List<Model> {
            var moving = models.filter { it.node.text("status") == "entfallen" && expired(it.node.date("validUntil")) }
            do {
                val used = (models - moving.toSet()).flatMap { modelRefs(it.node) }.toSet()
                val blocked = moving.filter { it.id in used }
                moving = moving - blocked.toSet()
            } while (blocked.isNotEmpty())
            return moving
        }

        private fun modelRefs(n: JsonNode): List<String> =
            listOfNotNull(n.at("/a/component").text(), n.at("/b/component").text()) +
                n.array("steps").flatMap { s -> listOf("from", "to", "via").mapNotNull { s.text(it) } } +
                n.array("subjects").map { it.asText() }

        private fun factRefs(n: JsonNode): List<String> =
            (n.array("basedOn") + n.array("previous").flatMap { it.array("basedOn") } + n.array("steps").flatMap { it.array("basedOn") })
                .map { it.asText() }

        private fun archiveFile(
            year: Int,
            m: Model,
        ) = archive.resolve("$year/model/${m.file.parent.fileName}/${m.file.fileName}")

        private fun moveEntry(m: Model) {
            val target = archiveFile(m.node.date("validUntil")!!.year, m)
            val existing = read(target) as? ObjectNode
            val node =
                if (existing == null) {
                    m.node
                } else {
                    build(m.node, states(existing) + m.node.array("previous").map { state(it, m.node) } + state(m.node, m.node))
                }
            put(m.file, target, "Eintrag entfallen seit ${m.node.text("validUntil")}", node)
            writes[m.file] = null
            newArchived.add(node)
        }

        /** Abgelaufene `previous:`-Stände wandern je Jahr in die gleichnamige Archivdatei, der Eintrag bleibt. */
        private fun moveStates(m: Model) {
            val old = m.node.array("previous").filter { expired(it.date("validUntil")) }
            if (old.isEmpty()) return
            old.groupBy { it.date("validUntil")!!.year }.forEach { (year, group) ->
                val target = archiveFile(year, m)
                val existing = read(target) as? ObjectNode
                val resolved = group.map { state(it, m.node) } + (existing?.let { states(it) } ?: emptyList())
                val node = build(existing ?: m.node.deepCopy(), resolved)
                put(m.file, target, "previous-Stand bis ${group.maxOf { it.text("validUntil")!! }}", node)
                newArchived.add(node)
            }
            val keep = m.node.array("previous").filter { it !in old }
            m.node.remove("previous")
            if (keep.isNotEmpty()) m.node.set<ArrayNode>("previous", yaml.createArrayNode().addAll(keep))
            writes[m.file] = m.node.also { clean(it) }
        }

        /** Alle Stände einer Archivdatei (oberster plus `previous:`) im `previous:`-Format. */
        private fun states(file: ObjectNode) = file.array("previous").map { state(it, file) } + state(file, file)

        /** Ein Stand im `previous:`-Format mit allen Textfeldern; Fehlendes kommt aus [current] (wie `stateAt`). */
        private fun state(
            s: JsonNode,
            current: JsonNode,
        ): JsonNode {
            val o = yaml.createObjectNode()
            o.set<JsonNode>("validFrom", s.get("validFrom"))
            o.set<JsonNode>("validUntil", s.get("validUntil"))
            textKeys.forEach { k -> (s.get(k) ?: current.get(k))?.let { o.set<JsonNode>(k, it.deepCopy()) } }
            o.set<JsonNode>("basedOn", s.get("basedOn").deepCopy())
            o.set<JsonNode>("status", s.get("status"))
            return o
        }

        /** Archiv-Eintrag: der neueste Stand steht oben, ältere in `previous:`; `revision` und `lastChange` aus [base]. */
        private fun build(
            base: ObjectNode,
            all: List<JsonNode>,
        ): ObjectNode {
            val sorted = all.sortedBy { it.text("validFrom") }
            val top = sorted.last()
            val node = base.deepCopy()
            listOf("validFrom", "validUntil", "basedOn", "status").plus(textKeys).forEach { k ->
                top.get(k)?.let { node.set<JsonNode>(k, it.deepCopy()) }
            }
            node.remove("previous")
            if (sorted.size > 1) node.set<ArrayNode>("previous", yaml.createArrayNode().addAll(sorted.dropLast(1)))
            return node
        }

        private fun archiveYamls(): List<Path> =
            if (archive.isDirectory()) Files.walk(archive).use { s -> s.filter { it.extension == "yaml" }.toList() } else emptyList()

        /** Modell-Einträge im Archiv: vorhandene Dateien (ohne die in diesem Lauf neu geschriebenen) plus neue. */
        private fun archivedNodes(): List<JsonNode> =
            newArchived + archiveYamls().filter { "/model/" in it.toString() && !writes.containsKey(it) }.map { yaml.readTree(it.toFile()) }

        /** Fakten (dann Quellen), die in `data/` niemand mehr braucht, wandern nach `archive/<Jahr der Verschiebung>/`. */
        private fun moveFacts(remaining: List<JsonNode>) {
            val used = remaining.flatMap { factRefs(it) }.toSet()
            val inArchive = archivedNodes().flatMap { factRefs(it) }.toSet()
            val year = today.year
            val left = mutableMapOf<String, Int>()
            files(data.resolve("facts")).forEach { f ->
                val facts = yaml.readTree(f.toFile())
                val (gone, stay) =
                    facts.partition {
                        it.text("id") !in used &&
                            (it.text("id") in inArchive || it.text("status") == "entfallen")
                    }
                left[f.nameWithoutExtension] = stay.size
                if (gone.isEmpty()) return@forEach
                val target = archive.resolve("$year/facts/${f.fileName}")
                val all = yaml.createArrayNode().addAll((read(target)?.toList() ?: emptyList()) + gone)
                gone.forEach { lines += "Fakt ${it.text("id")}: ${rel(f)} -> ${rel(target)}" }
                writes[target] = all
                writes[f] = if (stay.isEmpty()) null else yaml.createArrayNode().addAll(stay)
            }
            // Quellen, deren Fakten (auch) im Archiv liegen und von denen in data/ keiner mehr übrig ist.
            val factSources =
                (archiveYamls() + writes.filterValues { it != null }.keys)
                    .filter { it.parent.fileName.toString() == "facts" && it.startsWith(archive) }
                    .map { it.nameWithoutExtension }
                    .toSet()
            files(data.resolve("sources")).forEach { s ->
                val id = s.nameWithoutExtension
                if (left[id] == 0 && id in factSources) {
                    put(s, archive.resolve("$year/sources/${s.fileName}"), "Quelle $id", yaml.readTree(s.toFile()))
                    writes[s] = null
                }
            }
        }

        /** Entfernt `null`-Felder (oberste Ebene und `previous:`). */
        private fun clean(n: JsonNode) {
            if (n !is ObjectNode) return
            n
                .fieldNames()
                .asSequence()
                .toList()
                .filter { n.get(it).isNull }
                .forEach { n.remove(it) }
            n.array("previous").forEach { clean(it) }
        }
    }

    private fun JsonNode?.text(): String? = this?.takeIf { !it.isMissingNode && !it.isNull }?.asText()

    private fun JsonNode.text(k: String) = get(k).text()

    private fun JsonNode.date(k: String) = text(k)?.let(LocalDate::parse)

    private fun JsonNode.array(k: String): List<JsonNode> = get(k)?.takeIf { it.isArray }?.toList() ?: emptyList()
}

/** `archive [--dry-run] [--today <JJJJ-MM-TT>] [<Repo-Wurzel>]`; Exit 0 auch ohne Treffer. */
fun runArchive(
    args: Array<String>,
    out: PrintStream = System.out,
): Int {
    val list = args.toList()
    val today = list.indexOf("--today").takeIf { it >= 0 }?.let { LocalDate.parse(list.getOrNull(it + 1)) } ?: LocalDate.now()
    val root = Path.of(list.filterIndexed { i, a -> !a.startsWith("--") && (i == 0 || list[i - 1] != "--today") }.firstOrNull() ?: ".")
    val lines = Archiver.archive(root, today, ("--dry-run" in list || "--dry" in list))
    if (lines.isEmpty()) out.println("nichts zu archivieren") else lines.forEach(out::println)
    return 0
}

fun main(args: Array<String>): Unit = exitProcess(runArchive(args))
