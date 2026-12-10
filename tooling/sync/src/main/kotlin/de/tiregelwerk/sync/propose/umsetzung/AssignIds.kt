package de.tiregelwerk.sync.propose.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.extract.umsetzung.PackageLoop
import de.tiregelwerk.sync.gemeinsam.pruefung.requireCheck
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.listAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import de.tiregelwerk.sync.gemeinsam.umsetzung.Verdicts
import de.tiregelwerk.sync.sections.umsetzung.Toc
import de.tiregelwerk.sync.sections.umsetzung.TocEntry
import de.tiregelwerk.sync.verify.pruefung.verify
import de.tiregelwerk.sync.verify.umsetzung.Locate
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Eine Zuordnung in `fact-ids.yaml`: [change] ist `neu`, `gleich` oder `abweichend` (gegenüber dem Bestand in `data/facts/`).
 * Bei `abweichend` bleibt [id] die des Bestands; [newId] ist eine frische ID für den Fall `spec` (alter Fakt `entfallen`).
 */
data class FactIdEntry(
    val candidate: String,
    val id: String,
    val source: String,
    val change: String,
    val newId: String? = null,
)

/** Inhalt von `fact-ids.yaml`: [prefixes] je Quelle, davon neu vorgeschlagen [proposedPrefixes]. */
data class FactIds(
    val prefixes: Map<String, String>,
    val proposedPrefixes: Map<String, String>,
    val ids: List<FactIdEntry>,
)

/**
 * `assign-ids`: vergibt die Fakt-IDs deterministisch, der Agent übernimmt sie nur. Reihenfolge je Quelle:
 * Abschnitt (Position in `toc.yaml`), Position des Prüfzitats im Abschnittstext, Kandidaten-ID. Bestehende Fakten derselben Quelle
 * mit gleicher Anforderungs-ID und gleichem Abschnitt behalten ihre ID; neue IDs beginnen hinter der höchsten vorhandenen Nummer.
 */
object AssignIds {
    /** Ausgabedatei im Lauf; Report, Skill `propose` und Agent `bearbeiter` lesen sie. */
    const val OUTPUT = "fact-ids.yaml"
    private val FILE = Regex("[A-Za-z0-9_.-]+\\.txt")
    private val PREFIX = Regex("[A-Z0-9]{2,8}")
    private val WS = Regex("\\s+")

    private fun norm(s: String?) = s.orEmpty().replace(WS, " ").trim()

    private fun list(
        file: Path,
        key: String,
    ): List<JsonNode> {
        val tree = RunFiles.yaml.readTree(file.toFile())
        if (tree == null || tree.isMissingNode || tree.isNull) return emptyList()
        return requireNotNull(tree.listAt(key)) { "${file.fileName}: Liste `$key` fehlt" }
    }

    /** Vorschlag für den `factPrefix`: Quellen-ID ohne den Anfang bis zum ersten Unterstrich, groß, nur A-Z0-9, höchstens 8 Zeichen. */
    fun proposePrefix(sourceId: String): String {
        val raw =
            sourceId
                .substringAfter('_', sourceId)
                .uppercase()
                .filter { it in 'A'..'Z' || it in '0'..'9' }
                .take(8)
        require(PREFIX.matches(raw)) { "Kein factPrefix aus der Quellen-ID $sourceId ableitbar (2 bis 8 Zeichen A-Z0-9 nötig)" }
        return raw
    }

    /** Liest die Lauf-Dateien und `data/`, schreibt `fact-ids.yaml`. */
    fun run(
        root: Path,
        runId: String,
    ): FactIds {
        val dir = RunFiles.runDir(root, runId)
        PackageLoop.open(dir).let {
            require(it.isEmpty()) { "Pakete offen: ${it.joinToString()} (extract, verify, package-close, package-collect)" }
        }
        requireCheck(root, runId) { verify(complete = false) }
        val result = compute(root, dir)
        RunFiles.writeYaml(dir.resolve(OUTPUT), result)
        return result
    }

    private class Cand(
        val id: String,
        val source: String,
        val section: String,
        val quote: String,
        val statement: String,
        val requirement: String?,
    )

    private fun compute(
        root: Path,
        dir: Path,
    ): FactIds {
        val verified = list(dir.resolve("verified.yaml"), "verified").associateBy { it.str("candidate") }
        val located = list(dir.resolve("located.yaml"), "results").associateBy { it.str("candidate") }
        val all = list(dir.resolve("candidates.yaml"), "candidates")
        val seen = mutableSetOf<String>()
        val kept =
            all.mapNotNull { n ->
                val id = n.str("id") ?: throw IllegalArgumentException("candidates.yaml: Kandidat ohne id")
                require(seen.add(id)) { "candidates.yaml: Kandidat $id doppelt" }
                val v = verified[id]
                if (v.str("verdict") !in Verdicts.KEPT) return@mapNotNull null
                val source = n.str("source").orEmpty()
                require(RunFiles.SOURCE_ID.matches(source)) { "Ungültige Quellen-ID bei $id: $source" }
                val loc = v?.get("locator")?.takeIf { it.isObject } ?: located[id]?.get("locator")?.takeIf { it.isObject }
                val statement = Verdicts.adoptedStatement(v.str("verdict"), n.str("statement"), v.str("suggestedStatement"))
                Cand(id, source, n.str("section").orEmpty(), n.str("quote").orEmpty(), norm(statement), loc.str("requirement"))
            }
        val bySource = kept.groupBy { it.source }.toSortedMap()
        val (prefixes, proposed) = prefixes(root, bySource.keys)
        val entries = bySource.flatMap { (source, cands) -> assign(root, dir, source, prefixes.getValue(source), cands) }
        return FactIds(prefixes, proposed, entries)
    }

    /** `factPrefix` je Quelle: aus `data/sources/<id>.yaml`, sonst Vorschlag; Kollision mit einer anderen Quelle ist ein Fehler. */
    private fun prefixes(
        root: Path,
        sources: Set<String>,
    ): Pair<Map<String, String>, Map<String, String>> {
        val dir = root.resolve("data/sources")
        val taken = mutableMapOf<String, String>()
        if (Files.isDirectory(dir)) {
            Files.list(dir).use { s -> s.filter { it.toString().endsWith(".yaml") }.sorted().toList() }.forEach { f ->
                val n = RunFiles.yaml.readTree(f.toFile())
                val id = n.str("id") ?: f.fileName.toString().removeSuffix(".yaml")
                n.str("factPrefix")?.let { taken.putIfAbsent(it, id) }
            }
        }
        val prefixes = sortedMapOf<String, String>()
        val proposed = sortedMapOf<String, String>()
        for (source in sources) {
            val file = root.resolve("data/sources/$source.yaml")
            val existing = if (Files.exists(file)) RunFiles.yaml.readTree(file.toFile()).str("factPrefix") else null
            if (existing != null) {
                prefixes[source] = existing
                continue
            }
            val p = proposePrefix(source)
            val other = taken[p] ?: proposed.entries.firstOrNull { it.value == p }?.key
            require(other == null) {
                "factPrefix $p für $source kollidiert mit der Quelle $other. Anderes Kürzel nötig, bitte an die Hauptsitzung melden."
            }
            prefixes[source] = p
            proposed[source] = p
        }
        return prefixes to proposed
    }

    private fun assign(
        root: Path,
        dir: Path,
        source: String,
        prefix: String,
        cands: List<Cand>,
    ): List<FactIdEntry> {
        val toc = readToc(dir, source)
        val texts = mutableMapOf<String, String?>()

        fun text(section: String): String? =
            texts.getOrPut(section) {
                toc.firstOrNull { it.number == section }?.let {
                    if (!FILE.matches(it.file)) throw IOException("Ungültiger Dateiname im Inhaltsverzeichnis: ${it.file}")
                    Files.readString(dir.resolve("text/$source/${it.file}"))
                }
            }

        fun position(c: Cand) = text(c.section)?.let { Locate.find(it, c.quote)?.first } ?: Int.MAX_VALUE

        fun sectionIndex(c: Cand) = toc.indexOfFirst { it.number == c.section }.let { if (it < 0) Int.MAX_VALUE else it }
        val ordered =
            cands.sortedWith(
                compareBy<Cand> { sectionIndex(it) }
                    .thenBy { if (sectionIndex(it) == Int.MAX_VALUE) it.section else "" }
                    .thenBy { position(it) }
                    .thenBy { it.id },
            )

        val factsFile = root.resolve("data/facts/$source.yaml")
        val existing = if (Files.exists(factsFile)) list(factsFile, "facts") else emptyList()
        val number = Regex("F-${Regex.escape(prefix)}-(\\d+)")
        var next =
            (
                existing
                    .mapNotNull {
                        number
                            .matchEntire(it.str("id").orEmpty())
                            ?.groupValues
                            ?.get(1)
                            ?.toInt()
                    }.maxOrNull() ?: 0
            ) + 1
        val used = mutableSetOf<String>()
        return ordered.map { c ->
            val match =
                existing.firstOrNull { f ->
                    f.str("id") !in used &&
                        f.str("section") == c.section &&
                        f.get("locator").str("requirement") == c.requirement &&
                        (c.requirement != null || norm(f.str("statement")) == c.statement)
                }
            if (match != null) {
                used += match.str("id")!!
                if (norm(match.str("statement")) == c.statement) {
                    FactIdEntry(c.id, match.str("id")!!, source, "gleich")
                } else {
                    FactIdEntry(c.id, match.str("id")!!, source, "abweichend", "F-$prefix-%03d".format(next++))
                }
            } else {
                FactIdEntry(c.id, "F-$prefix-%03d".format(next++), source, "neu")
            }
        }
    }

    private fun readToc(
        dir: Path,
        source: String,
    ): List<TocEntry> {
        val file = dir.resolve("text/$source/toc.yaml")
        require(Files.exists(file)) { "Kein Inhaltsverzeichnis für $source (sections gelaufen?)" }
        return RunFiles.yaml.readValue(file.toFile(), Toc::class.java).sections
    }
}
