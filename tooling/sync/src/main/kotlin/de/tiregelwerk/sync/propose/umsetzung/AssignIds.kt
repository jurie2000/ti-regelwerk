package de.tiregelwerk.sync.propose.umsetzung

import de.tiregelwerk.sync.extract.umsetzung.PackageState
import de.tiregelwerk.sync.gemeinsam.pruefung.requireCheck
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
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

    /** Form einer Fakt-ID (`F-<factPrefix>-<Nummer>`), wie sie diese Datei vergibt; `draft-facts` prüft damit seine Eingabe. */
    val FACT_ID = Regex("F-${PREFIX.pattern}-[0-9]{3,}")

    private fun norm(s: String?) = KeptCandidates.norm(s)

    private fun list(
        file: Path,
        key: String,
    ) = KeptCandidates.list(file, key)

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
        PackageState.requireComplete(dir)
        requireCheck(root, runId) { verify(complete = false) }
        val result = compute(root, dir)
        RunFiles.writeYaml(dir.resolve(OUTPUT), result)
        return result
    }

    private fun compute(
        root: Path,
        dir: Path,
    ): FactIds {
        val kept = KeptCandidates.read(dir)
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
        cands: List<KeptCandidate>,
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

        fun position(c: KeptCandidate) = text(c.section)?.let { Locate.find(it, c.quote)?.first } ?: Int.MAX_VALUE

        fun sectionIndex(c: KeptCandidate) = toc.indexOfFirst { it.number == c.section }.let { if (it < 0) Int.MAX_VALUE else it }
        val ordered =
            cands.sortedWith(
                compareBy<KeptCandidate> { sectionIndex(it) }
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
