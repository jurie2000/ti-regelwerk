package de.tiregelwerk.sync.triage.umsetzung

import de.tiregelwerk.model.Catalog
import de.tiregelwerk.model.CatalogLoader
import de.tiregelwerk.sync.gemeinsam.pruefung.shown
import de.tiregelwerk.sync.gemeinsam.umsetzung.MODES
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path

/**
 * Was sich aus dem Auftrag ohne Sprachverständnis ergibt: [mode] ist das erste Wort, [ids] und [sourceHints] sind
 * Kennungen, die es in `data/` gibt. Ist etwas unklar, steht es in [question] und der Lauf hält an. [hasText] sagt,
 * ob nach dem Modus noch Text steht. Er zählt nur ohne [question].
 */
data class TriageDerivation(
    val mode: String?,
    val ids: List<String>,
    val sourceHints: List<String>,
    val question: String?,
    val hasText: Boolean,
)

/** Inhalt von `triage.yaml` nach `triage`. Felder ohne Wert (`mode`, `question`) schreibt `RunFiles.yaml` nicht. */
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
 * `sourceHints` ergänzt das LLM (Skill `spec-sync-triage`), `check --step triage` vergleicht danach.
 */
object Triage {
    private val FACT_ID = Regex("F-[A-Z0-9]{2,8}-[0-9]{3,}", RegexOption.IGNORE_CASE)
    private val WORD = Regex("[A-Za-z0-9_.-]+")

    fun run(
        root: Path,
        runId: String,
    ): TriageDerivation {
        val dir = RunFiles.runDir(root, runId)
        val file = dir.resolve("triage.yaml")
        require(!Files.exists(file)) {
            "triage: ${root.relativize(file)} gibt es schon. Der Auftrag eines Laufs bleibt gleich, Abhilfe: neuen Lauf mit prepare starten"
        }
        val derivation = derive(auftrag(dir), data(root))
        RunFiles.writeYaml(file, TriageFile(derivation.mode, "", emptyList(), derivation.sourceHints, derivation.ids, derivation.question))
        return derivation
    }

    /** `auftrag` aus `state.json` des Laufs. */
    fun auftrag(dir: Path): String =
        RunFiles.json
            .readTree(dir.resolve("state.json").toFile())["auftrag"]
            ?.asText()
            .orEmpty()

    /** `data/` des Repos. Fehlt das Verzeichnis, ist das ein Fehler und kein leerer Katalog. */
    fun data(root: Path): Catalog {
        val dir = root.resolve("data")
        if (!Files.isDirectory(dir)) throw NoSuchFileException(dir.toString())
        return CatalogLoader.loadTree(dir)
    }

    fun derive(
        auftrag: String,
        data: Catalog,
    ): TriageDerivation {
        val words = words(auftrag)
        if (words.isEmpty()) return TriageDerivation("spec", emptyList(), emptyList(), null, hasText = false)
        val mode = words.first()
        if (mode !in MODES) {
            val question = "Modus fehlt: Das erste Wort des Auftrags ist ${shown(mode)}, erlaubt sind ${MODES.joinToString()}"
            return TriageDerivation(null, emptyList(), emptyList(), question, hasText = false)
        }
        val rest = words.drop(1)
        val sources = data.sources.map { it.id }.toSet()
        val facts = data.facts.associate { it.id to it.source }
        val entries = data.modelEntries.map { it.id }.toSet()
        val factLike = rest.filter { FACT_ID.matches(it) }
        val named = rest.filter { it in sources }
        val found =
            if (mode == "korrektur") (factLike.filter { it in facts } + rest.filter { it in entries } + named).distinct() else emptyList()
        val hints = (named + found.mapNotNull { facts[it] }).distinct()
        val versions = data.sources.associate { it.id to it.version }
        val question = question(mode, factLike, factLike.filter { it !in facts }, found, named.associateWith { versions.getValue(it) })
        return TriageDerivation(mode, found, hints, question, hasText = rest.isNotEmpty())
    }

    /** Wörter des Auftrags: Buchstaben, Ziffern, `_`, `.` und `-`, alles andere trennt. Punkte und Striche am Rand entfallen. */
    internal fun words(auftrag: String) =
        WORD
            .findAll(auftrag)
            .map { it.value.trim('.', '-') }
            .filter { it.isNotEmpty() }
            .toList()

    private fun question(
        mode: String,
        factLike: List<String>,
        unknown: List<String>,
        found: List<String>,
        known: Map<String, String>,
    ) = when {
        mode == "neu" && known.isNotEmpty() ->
            "Die Quelle ${known.keys.first()} ist schon in data/ (Version ${known.values.first()}). neu gilt für Quellen, die es noch nicht gibt. Meinst du spec?"
        unknown.isNotEmpty() -> "Kennung ${shown(unknown.first())} gibt es in data/facts nicht (Schreibweise prüfen)"
        mode != "korrektur" && factLike.isNotEmpty() ->
            "Der Auftrag nennt Fakt-Kennungen, aber der Modus ist $mode. Sie gelten nur bei korrektur, und ein Lauf hat einen Modus"
        mode == "korrektur" && found.isEmpty() -> "korrektur nennt keine Kennung, die es in data/ gibt (Fakt, Eintrag oder Quelle)"
        else -> null
    }
}
