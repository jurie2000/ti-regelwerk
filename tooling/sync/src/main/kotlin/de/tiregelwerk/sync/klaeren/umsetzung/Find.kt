package de.tiregelwerk.sync.klaeren.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.MODES
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import de.tiregelwerk.sync.triage.umsetzung.Triage
import de.tiregelwerk.sync.vorbereitung.pruefung.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * Ergebnis von `find`. [mode] ist das erste Wort, wenn es ein Modus ist. [onlyIds] sagt, dass der Auftrag nur aus Modus und
 * Kennungen besteht, die es in `data/` gibt (Schnellpfad, keine Klärung nötig). [state] nennt den Vergleich mit `origin/main`.
 * Die übrigen Felder sind Belege aus [Evidence], ohne Urteil. [truncated] nennt Listen, die auf fünf Einträge gekürzt sind.
 */
data class FindResult(
    val text: String,
    val mode: String?,
    val onlyIds: Boolean,
    val state: String,
    val hits: List<Hit>,
    val links: List<Link>,
    val unlinkedPairs: List<List<String>>,
    val flows: List<EntryRef>,
    val rules: List<EntryRef>,
    val facts: List<FactRef>,
    val unrecognized: List<String>,
    val truncated: List<String>,
)

/**
 * `find`: sucht zu einem vagen Satz Belege in `data/` des Haupt-Checkouts (Schritt „Auftrag klären“, vor dem Lauf). Prüft
 * zuerst, ob `data/` dem Stand `origin/main` entspricht, sonst bricht es mit Abhilfe ab. Liest nur, schreibt nichts und
 * urteilt nicht. Ist `origin/main` nicht abrufbar, steht das in [FindResult.state] und die Suche läuft trotzdem.
 */
class Find(
    runner: Runner = SystemRunner,
) {
    private val git = Git(runner, "find")

    fun run(
        root: Path,
        text: String,
    ): FindResult {
        val state = checkState(root)
        val data = Triage.data(root)
        val evidence = Search(data, synonyms(root)).run(text)
        val words = Triage.words(text)
        val mode = words.firstOrNull()?.takeIf { it in MODES }
        val known = data.sources.map { it.id } + data.facts.map { it.id } + data.modelEntries.map { it.id }
        val onlyIds = mode != null && words.drop(1).all { it in known }
        return FindResult(
            text = text,
            mode = mode,
            onlyIds = onlyIds || words.isEmpty(),
            state = state,
            hits = evidence.hits,
            links = evidence.links,
            unlinkedPairs = evidence.unlinkedPairs,
            flows = evidence.flows,
            rules = evidence.rules,
            facts = evidence.facts,
            unrecognized = evidence.unrecognized,
            truncated = evidence.truncated,
        )
    }

    /** `data/` muss dem Stand von `origin/main` entsprechen, sonst wären „nicht gefunden“ und „gefunden“ nicht verlässlich. */
    private fun checkState(root: Path): String {
        val fetched = git.call(root, "fetch", "--quiet", "origin", "main").exit == 0
        val differing =
            lines(git.ok(root, "diff", "--name-only", "origin/main", "--", "data")) +
                lines(git.ok(root, "ls-files", "--others", "--exclude-standard", "--", "data"))
        require(differing.isEmpty()) {
            "find: data/ im Haupt-Checkout $root weicht von origin/main ab (${differing.take(MAX_SHOWN).joinToString()}). " +
                "Abhilfe: git -C $root switch main, dann git -C $root pull --ff-only, lokale Änderungen vorher sichern"
        }
        return if (fetched) "data/ entspricht origin/main" else "origin/main nicht abrufbar, verglichen mit dem zuletzt geholten Stand"
    }

    private fun lines(out: String) = out.lines().filter { it.isNotBlank() }

    /** Abkürzungen und verbotene Wörter der Begriffe aus `rules/vocabulary.yaml`. Fehlt die Datei, gibt es keine Synonyme. */
    private fun synonyms(root: Path): List<Synonym> {
        val file = root.resolve("rules/vocabulary.yaml")
        if (!Files.isRegularFile(file)) return emptyList()
        val terms = RunFiles.yaml.readTree(file.toFile())["terms"] ?: return emptyList()
        return terms.flatMap { t ->
            val term = t["term"]?.asText() ?: return@flatMap emptyList()
            listOf("aliasOnly", "forbidden").flatMap { key -> t[key]?.map { Synonym(it.asText(), term) }.orEmpty() }
        }
    }

    private companion object {
        const val MAX_SHOWN = 5
    }
}
