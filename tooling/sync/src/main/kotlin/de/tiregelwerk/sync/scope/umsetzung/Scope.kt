package de.tiregelwerk.sync.scope.umsetzung

import com.fasterxml.jackson.module.kotlin.convertValue
import de.tiregelwerk.model.CatalogLoader
import de.tiregelwerk.model.Flow
import de.tiregelwerk.sync.discover.pruefung.auswahl
import de.tiregelwerk.sync.discover.umsetzung.Catalog
import de.tiregelwerk.sync.discover.umsetzung.CatalogEntry
import de.tiregelwerk.sync.gemeinsam.pruefung.requireCheck
import de.tiregelwerk.sync.gemeinsam.umsetzung.Fetcher
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.texts
import de.tiregelwerk.sync.sourcescheck.umsetzung.ScopeSource
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/** Inhalt von `scope.yaml`: [sources] ist die Eingabe für `sources-check`, [entries] die über `basedOn` betroffenen Einträge. */
data class ScopeResult(
    val mode: String,
    val sources: List<ScopeSource>,
    val entries: List<String>,
    val newSources: List<String>,
)

/** Eine Zeile für die Befehle `scope` und `fetch`. */
fun ScopeResult.summary() = "${sources.size} Quellen (${newSources.size} neu), ${entries.size} Einträge"

/** Auswahl des LLM aus dem Katalog (`selection.yaml`, Schritt `discover`). */
data class Selected(
    val url: String,
    val reason: String? = null,
)

/**
 * `scope`: bestimmt aus `auftrag.yaml` die betroffenen Quellen in `data/` (id, Titel oder
 * Fakten treffen ein Stichwort, `sourceHints` oder `ids`), alle Modell-Einträge, die über `basedOn` an deren Fakten hängen,
 * und bei Modus `neu` die neuen Quellen aus `selection.yaml`. Neue URLs müssen im Katalog stehen (oder wörtlich im Auftrag)
 * und auf einem erlaubten Host liegen.
 */
object Scope {
    private val DOC_NAME = Regex("""/docs/([A-Za-z]+)/(\1_[^/]+)/""")

    fun run(
        root: Path,
        runId: String,
        fetcher: Fetcher = Fetcher(),
    ): ScopeResult {
        val dir = RunFiles.runDir(root, runId)
        requireCheck(root, runId) { auswahl() }
        val auftrag = RunFiles.yaml.readTree(dir.resolve(RunFiles.AUFTRAG).toFile())
        val mode = RunFiles.mode(auftrag)

        val terms = (auftrag.texts("keywords") + auftrag.texts("sourceHints")).map { it.lowercase() }
        val ids = auftrag.texts("ids")

        val data = CatalogLoader.loadTree(root.resolve("data"))
        val factsBySource = data.facts.groupBy { it.source }

        fun hit(text: String) = terms.any { text.lowercase().contains(it) }
        val matched = linkedSetOf<String>()
        for (source in data.sources) {
            val byTerm = hit(source.id) || hit(source.title) || factsBySource[source.id].orEmpty().any { hit(it.statement) }
            val all = mode == "spec" && terms.isEmpty() && ids.isEmpty()
            if (byTerm || all) matched += source.id
        }
        val factSource = data.facts.associate { it.id to it.source }
        for (id in ids) {
            matched += listOfNotNull(id.takeIf { s -> data.sources.any { it.id == s } }, factSource[id])
            data.modelEntries.firstOrNull { it.id == id }?.let { e -> matched += basedOn(e).mapNotNull(factSource::get) }
        }

        val matchedFacts =
            data.facts
                .filter { it.source in matched }
                .map { it.id }
                .toSet()
        val entries =
            data.modelEntries
                .filter { e -> basedOn(e).any { it in matchedFacts } || e.id in ids }
                .map { it.id }
                .sorted()
        val sources =
            data.sources
                .filter { it.id in matched }
                .map { ScopeSource(it.id, it.url, it.version, it.sha256) }
                .toMutableList()

        val newSources = if (mode == "neu") selectNew(dir, fetcher, sources.map { it.id }.toSet()) else emptyList()
        val result = ScopeResult(mode, sources + newSources, entries, newSources.map { it.id })
        RunFiles.writeYaml(dir.resolve("scope.yaml"), result)
        return result
    }

    /** Alle Stände eines Eintrags (aktuell, früher, Ablaufschritte) nennen ihre Fakten in `basedOn`. */
    private fun basedOn(e: de.tiregelwerk.model.ModelEntry): List<String> =
        e.basedOn + e.previous.flatMap { it.basedOn } + ((e as? Flow)?.steps?.flatMap { it.basedOn }.orEmpty())

    private fun selectNew(
        dir: Path,
        fetcher: Fetcher,
        known: Set<String>,
    ): List<ScopeSource> {
        val selectionFile = dir.resolve("selection.yaml")
        if (!Files.exists(selectionFile)) return emptyList()
        val selected =
            RunFiles.yaml.convertValue<List<Selected>>(
                RunFiles.yaml.readTree(selectionFile.toFile())["selected"] ?: return emptyList(),
            )
        val catalogFile = dir.resolve("catalog.yaml")
        val catalog =
            if (Files.exists(catalogFile)) {
                RunFiles.yaml.convertValue<List<CatalogEntry>>(
                    RunFiles.yaml.readTree(catalogFile.toFile())["entries"] ?: return emptyList(),
                )
            } else {
                emptyList()
            }
        val auftrag =
            dir
                .resolve("state.json")
                .takeIf {
                    Files.exists(it)
                }?.let { RunFiles.json.readTree(it.toFile())["auftrag"]?.asText() }
                .orEmpty()
        val found = linkedMapOf<String, ScopeSource>()
        for (s in selected) {
            fetcher.requireAllowed(URI.create(s.url), "Neue Quelle")
            Catalog.requireListed(s.url, catalog, auftrag)
            val id =
                DOC_NAME.find(URI.create(s.url).path)?.groupValues?.get(2)
                    ?: throw IllegalArgumentException("Keine Quellen-ID aus URL ableitbar: ${s.url}")
            if (id !in known) found.putIfAbsent(id, ScopeSource(id, s.url))
        }
        return found.values.toList()
    }
}
