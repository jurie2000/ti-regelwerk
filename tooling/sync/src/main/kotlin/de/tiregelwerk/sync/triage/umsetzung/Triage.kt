package de.tiregelwerk.sync.triage.umsetzung

import de.tiregelwerk.model.Catalog
import de.tiregelwerk.model.CatalogLoader
import de.tiregelwerk.sync.gemeinsam.umsetzung.MODES
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import java.nio.file.Files
import java.nio.file.Path

/**
 * Was sich aus dem Auftrag ohne Sprachverständnis ergibt: [mode] ist das erste Wort, [ids] und [sourceHints] sind
 * Kennungen, die es in `data/` gibt. Ist etwas unklar, steht es in [question] und der Lauf hält an. [hasText] sagt,
 * ob nach dem Modus noch Text steht (sonst darf `keywords` nur leer sein).
 */
data class TriageBase(
    val mode: String?,
    val ids: List<String>,
    val sourceHints: List<String>,
    val question: String?,
    val hasText: Boolean,
)

/** Inhalt von `triage.yaml` nach `triage`: [area] und [keywords] füllt das LLM, `null` und `question` entfallen. */
private data class TriageFile(
    val mode: String?,
    val area: String,
    val keywords: List<String>,
    val sourceHints: List<String>,
    val ids: List<String>,
    val question: String?,
)

/**
 * `triage`: legt `triage.yaml` mit dem an, was das Script sicher weiß ([derive]). `area`, `keywords` und weitere
 * `sourceHints` ergänzt das LLM (Skill `spec-sync-triage`); `check --step triage` vergleicht danach.
 */
object Triage {
    private val FACT_ID = Regex("F-[A-Z0-9]{2,8}-[0-9]{3,}")
    private const val MAX_SHOWN = 40

    fun run(
        root: Path,
        runId: String,
    ): TriageBase {
        val dir = RunFiles.runDir(root, runId)
        val file = dir.resolve("triage.yaml")
        require(!Files.exists(file)) { "triage: ${root.relativize(file)} gibt es schon. Abhilfe: Datei prüfen, nicht überschreiben" }
        val base = derive(auftrag(dir), CatalogLoader.loadTree(root.resolve("data")))
        RunFiles.writeYaml(file, TriageFile(base.mode, "", emptyList(), base.sourceHints, base.ids, base.question))
        return base
    }

    /** `auftrag` aus `state.json` des Laufs. */
    fun auftrag(dir: Path): String =
        RunFiles.json
            .readTree(dir.resolve("state.json").toFile())["auftrag"]
            ?.asText()
            .orEmpty()

    fun derive(
        auftrag: String,
        data: Catalog,
    ): TriageBase {
        val words =
            auftrag
                .trim()
                .split(Regex("\\s+"))
                .map { it.trimEnd('.', ',', ':') }
                .filter { it.isNotEmpty() }
        if (words.isEmpty()) return TriageBase("spec", emptyList(), emptyList(), null, hasText = false)
        val mode = words.first()
        if (mode !in MODES) {
            val question = "Modus fehlt: Das erste Wort des Auftrags ist ${shown(mode)}, erlaubt sind ${MODES.joinToString()}"
            return TriageBase(null, emptyList(), emptyList(), question, hasText = words.size > 1)
        }
        val rest = words.drop(1)
        val sources = data.sources.map { it.id }.toSet()
        val facts = data.facts.associate { it.id to it.source }
        val entries = data.modelEntries.map { it.id }.toSet()
        val factLike = rest.filter { FACT_ID.matches(it) }
        val unknown = factLike.filter { it !in facts }
        val named = rest.filter { it in sources }
        val found =
            if (mode == "korrektur") (factLike.filter { it in facts } + rest.filter { it in entries } + named).distinct() else emptyList()
        val hints = (named + found.mapNotNull { facts[it] }).distinct()
        val question =
            when {
                unknown.isNotEmpty() -> "Kennung ${shown(unknown.first())} gibt es in data/facts nicht"
                mode != "korrektur" && factLike.isNotEmpty() ->
                    "Der Auftrag nennt Fakt-Kennungen, aber der Modus ist $mode; sie gelten nur bei korrektur. Ein Lauf hat einen Modus"
                else -> null
            }
        return TriageBase(mode, found, hints, question, hasText = rest.isNotEmpty())
    }

    private fun shown(word: String) = if (word.length <= MAX_SHOWN) word else word.take(MAX_SHOWN - 1) + "…"
}
