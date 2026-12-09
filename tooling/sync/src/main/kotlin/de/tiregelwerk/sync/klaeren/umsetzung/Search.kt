package de.tiregelwerk.sync.klaeren.umsetzung

import de.tiregelwerk.model.Catalog
import de.tiregelwerk.model.Component
import de.tiregelwerk.model.Connection
import de.tiregelwerk.model.Flow
import de.tiregelwerk.model.ModelEntry
import de.tiregelwerk.model.Rule
import de.tiregelwerk.sync.triage.umsetzung.Triage

/** Ein Eintrag aus `data/`, wie ihn `find` nennt: Art, Kennung, Name, Status und die Quellen seiner Fakten. */
data class EntryRef(
    val kind: String,
    val id: String,
    val name: String?,
    val status: String,
    val facts: Int,
    val sources: List<String>,
)

/** Ein Wort aus dem Satz und der Eintrag, den es trifft. [how]: exact, part (Namensteil), similar (Tippfehler) oder synonym. */
data class Hit(
    val word: String,
    val how: String,
    val entry: EntryRef,
)

data class Link(
    val connection: EntryRef,
    val a: String,
    val b: String,
    val ends: String,
)

/** Ein Fakt. [named]: Der Satz nennt seine Kennung. Sonst zählt [score] die getroffenen Inhaltswörter. */
data class FactRef(
    val id: String,
    val source: String,
    val statement: String,
    val score: Int,
    val named: Boolean = false,
)

/** Synonym aus `rules/vocabulary.yaml`: [word] ist eine Abkürzung oder ein verbotenes Wort für [term]. */
data class Synonym(
    val word: String,
    val term: String,
)

data class Evidence(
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
 * Belege zu einem Satz aus `data/`. Reine Suche ohne Urteil: Sie nennt, welche Wörter welche Einträge treffen und wie
 * (exakt, Namensteil, Tippfehler, Synonym), aber nie, ob etwas „aufgenommen“ ist. Das entscheidet das LLM mit dem Menschen.
 */
internal class Search(
    private val data: Catalog,
    private val synonyms: List<Synonym> = emptyList(),
) {
    private val factSource = data.facts.associate { it.id to it.source }

    fun run(text: String): Evidence {
        val named = namedIds(text)
        val sentence = tokens(named.fold(text) { acc, id -> acc.replace(id, " ") })
        val hits = (idHits(named) + entryHits(sentence) + sourceHits(sentence)).distinctBy { Triple(it.word, it.entry.kind, it.entry.id) }
        val components = hits.filter { it.entry.kind == "component" }.map { it.entry.id }.distinct()
        val links = links(components)
        val flows = flows(hits, components)
        val rules = rules(components)
        val matched = hits.flatMap { it.word.split(' ') }.toSet()
        return Evidence(
            hits = hits,
            links = links.take(MAX_LISTED),
            unlinkedPairs = unlinkedPairs(components, links),
            flows = flows.take(MAX_LISTED),
            rules = rules.take(MAX_LISTED),
            facts = namedFacts(named) + facts(sentence),
            unrecognized = contentWords(sentence).filter { it !in matched },
            truncated =
                listOf(
                    "links" to links,
                    "flows" to flows,
                    "rules" to rules,
                ).filter { it.second.size > MAX_LISTED }.map { it.first },
        )
    }

    /** Wörter des Satzes, die genau eine Kennung in `data/` sind. Sie zählen nicht als Namen, sonst träfe `F-KT-001` den Alias KT. */
    private fun namedIds(text: String): List<String> {
        val known = data.sources.map { it.id } + data.facts.map { it.id } + data.modelEntries.map { it.id }
        return Triage.words(text).filter { it in known }.distinct()
    }

    private fun idHits(ids: List<String>): List<Hit> =
        ids.flatMap { id ->
            data.modelEntries.filter { it.id == id }.map { Hit(id, "id", ref(it)) } +
                data.sources.filter { it.id == id }.map { Hit(id, "id", sourceRef(it.id, it.title)) }
        }

    private fun namedFacts(ids: List<String>): List<FactRef> =
        data.facts.filter { it.id in ids }.map { FactRef(it.id, it.source, it.statement.take(MAX_STATEMENT), 0, named = true) }

    /** Alle Namen, Aliase und Kennungen, unter denen ein Eintrag im Satz stehen kann, als Wortfolgen. */
    private fun phrases(entry: ModelEntry): List<List<String>> =
        (listOfNotNull(entry.name) + entry.aliases + entry.id).map { tokens(it) }.filter { it.isNotEmpty() }.distinct()

    private fun entryHits(sentence: List<String>): List<Hit> =
        data.modelEntries.filter { it is Component || it is Flow }.flatMap { entry ->
            val ref = ref(entry)
            val exact =
                phrases(entry).mapNotNull { phrase ->
                    phrase.takeIf { contains(sentence, it) }?.let { Hit(it.joinToString(" "), "exact", ref) }
                }
            val viaSynonym = synonymHits(sentence, entry, ref)
            if (exact.isNotEmpty() || viaSynonym.isNotEmpty()) exact + viaSynonym else fuzzyHits(sentence, entry, ref)
        }

    private fun synonymHits(
        sentence: List<String>,
        entry: ModelEntry,
        ref: EntryRef,
    ): List<Hit> {
        val mine = phrases(entry)
        return synonyms
            .filter { s -> tokens(s.term) in mine && contains(sentence, tokens(s.word)) }
            .map { Hit(tokens(it.word).joinToString(" "), "synonym", ref) }
    }

    /** Teile mehrteiliger Namen und Tippfehler. Nur Wörter ab sechs Zeichen, sonst gäbe es zu viele Zufallstreffer. */
    private fun fuzzyHits(
        sentence: List<String>,
        entry: ModelEntry,
        ref: EntryRef,
    ): List<Hit> {
        val parts = phrases(entry).flatMap { phrase -> phrase.filter { it.length >= MIN_PART && it !in STOPWORDS } }.distinct()
        val candidates = sentence.filter { it !in STOPWORDS }.distinct()
        val part = candidates.filter { it in parts }.map { Hit(it, "part", ref) }
        val typo = candidates.filter { c -> c !in parts && parts.any { similar(c, it) } }.map { Hit(it, "similar", ref) }
        return part + typo
    }

    private fun sourceHits(sentence: List<String>): List<Hit> =
        data.sources.flatMap { source ->
            listOf(source.id, source.title)
                .map { tokens(it) }
                .filter { it.isNotEmpty() && contains(sentence, it) }
                .map { Hit(it.joinToString(" "), "exact", sourceRef(source.id, source.title)) }
        }

    private fun links(components: List<String>): List<Link> =
        data.connections.mapNotNull { c ->
            val a = c.a.component
            val b = c.b.component
            val both = a in components && b in components
            val one = components.size == 1 && (a in components || b in components)
            if (both || one) Link(ref(c), a, b, if (both) "both" else "one") else null
        }

    private fun unlinkedPairs(
        components: List<String>,
        links: List<Link>,
    ): List<List<String>> {
        val linked = links.filter { it.ends == "both" }.map { setOf(it.a, it.b) }
        return components.flatMapIndexed { i, a -> components.drop(i + 1).map { b -> listOf(a, b) } }.filter {
            setOf(it[0], it[1]) !in
                linked
        }
    }

    private fun flows(
        hits: List<Hit>,
        components: List<String>,
    ): List<EntryRef> {
        val byName = hits.filter { it.entry.kind == "flow" }.map { it.entry.id }.toSet()
        return data.flows
            .filter { f -> f.id in byName || (components.size >= 2 && components.all { c -> f.steps.any { it.from == c || it.to == c } }) }
            .map { ref(it) }
    }

    private fun rules(components: List<String>): List<EntryRef> =
        data.rules.filter { r -> r.subjects.isNotEmpty() && components.containsAll(r.subjects) }.map { ref(it) }

    /** Fakten, deren Aussage mindestens zwei Inhaltswörter des Satzes trifft (bei nur einem Inhaltswort reicht eines). */
    private fun facts(sentence: List<String>): List<FactRef> = allFacts(sentence).take(MAX_FACTS)

    private fun allFacts(sentence: List<String>): List<FactRef> {
        val words = contentWords(sentence)
        if (words.isEmpty()) return emptyList()
        val needed = minOf(2, words.size)
        return data.facts
            .map { f ->
                val tokens = tokens(f.statement)
                FactRef(f.id, f.source, f.statement.take(MAX_STATEMENT), words.count { w -> tokens.any { sameStem(it, w) } })
            }.filter { it.score >= needed }
            .sortedWith(compareByDescending<FactRef> { it.score }.thenBy { it.id })
    }

    /** Gleiches Wort oder Wortanfang (Mehrzahl, Beugung): das kürzere hat mindestens fünf Zeichen und 70 % der Länge des längeren. */
    private fun sameStem(
        a: String,
        b: String,
    ): Boolean {
        val (short, long) = if (a.length <= b.length) a to b else b to a
        return a == b || (short.length >= MIN_STEM && short.length * PERCENT >= long.length * MIN_SHARE && long.startsWith(short))
    }

    private fun contains(
        sentence: List<String>,
        phrase: List<String>,
    ) = phrase.isNotEmpty() && sentence.windowed(phrase.size).any { it == phrase }

    private fun ref(entry: ModelEntry): EntryRef {
        val kind =
            when (entry) {
                is Component -> "component"
                is Connection -> "connection"
                is Flow -> "flow"
                is Rule -> "rule"
                else -> "entry"
            }
        val facts = entry.basedOn
        return EntryRef(kind, entry.id, entry.name, status(entry), facts.size, facts.mapNotNull { factSource[it] }.distinct().sorted())
    }

    private fun status(entry: ModelEntry) =
        when (entry.status.name) {
            "BESTAETIGT" -> "bestätigt"
            else -> entry.status.name.lowercase()
        }

    private fun sourceRef(
        id: String,
        title: String,
    ) = EntryRef("source", id, title, "aktuell", data.facts.count { it.source == id }, listOf(id))

    private companion object {
        const val MIN_PART = 6
        const val MIN_STEM = 5
        const val MIN_SHARE = 70
        const val PERCENT = 100
        const val MAX_FACTS = 5
        const val MAX_LISTED = 5
        const val MAX_STATEMENT = 300
    }
}
