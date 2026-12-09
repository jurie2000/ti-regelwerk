package de.tiregelwerk.sync.klaeren.umsetzung

import com.fasterxml.jackson.annotation.JsonValue
import de.tiregelwerk.model.Catalog
import de.tiregelwerk.model.Component
import de.tiregelwerk.model.Connection
import de.tiregelwerk.model.Flow
import de.tiregelwerk.model.ModelEntry
import de.tiregelwerk.model.Rule
import de.tiregelwerk.model.Status
import de.tiregelwerk.sync.gemeinsam.umsetzung.Catalogs
import de.tiregelwerk.sync.gemeinsam.umsetzung.Words

/** Art eines Eintrags in `data/`. */
enum class Kind(
    @get:JsonValue val json: String,
) {
    COMPONENT("component"),
    CONNECTION("connection"),
    FLOW("flow"),
    RULE("rule"),
    SOURCE("source"),
}

/** Wie ein Wort einen Eintrag trifft, vom sichersten zum unsichersten. */
enum class How(
    @get:JsonValue val json: String,
) {
    ID("id"),
    EXACT("exact"),
    SYNONYM("synonym"),
    PART("part"),
    SIMILAR("similar"),
}

/** Ob beide Enden einer Verbindung im Satz genannt sind oder nur eines. */
enum class Ends(
    @get:JsonValue val json: String,
) {
    BOTH("both"),
    ONE("one"),
}

/** Ein Eintrag aus `data/`, wie ihn `find` nennt: Art, Kennung, Name, Status und die Quellen seiner Fakten. */
data class EntryRef(
    val kind: Kind,
    val id: String,
    val name: String?,
    val status: Status?,
    val facts: Int,
    val sources: List<String>,
)

/** Ein Wort aus dem Satz und der Eintrag, den es trifft. */
data class Hit(
    val word: String,
    val how: How,
    val entry: EntryRef,
)

data class Link(
    val connection: EntryRef,
    val a: String,
    val b: String,
    val ends: Ends,
)

/** Ein Fakt. [named]: Der Satz nennt seine Kennung. Sonst zählt [score] die getroffenen Inhaltswörter. */
data class FactRef(
    val id: String,
    val source: String,
    val statement: String,
    val score: Int,
    val named: Boolean = false,
)

/** Abkürzung oder verbotenes Wort ([word]) für einen Begriff ([term]) aus `rules/vocabulary.yaml`. */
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
    /** Listen, die gekürzt sind, mit ihrer vollen Länge. */
    val truncated: Map<String, Int>,
)

/**
 * Belege zu einem Satz aus `data/`. Reine Suche ohne Urteil: Sie nennt, welche Wörter welche Einträge treffen und wie
 * (Kennung, exakt, Synonym, Namensteil, Tippfehler), aber nie, ob etwas „aufgenommen“ ist. Das entscheidet das LLM mit dem Menschen.
 */
internal class Search(
    private val data: Catalog,
    synonyms: List<Synonym> = emptyList(),
) {
    private val factSource = data.facts.associate { it.id to it.source }
    private val knownIds = Catalogs.knownIds(data)
    private val searchable = data.modelEntries.filter { it is Component || it is Flow }.map { it to phrases(it) }
    private val synonymPhrases = synonyms.map { tokens(it.word) to tokens(it.term) }.filter { it.first.isNotEmpty() }
    private val factTokens by lazy { data.facts.map { it to tokens(it.statement) } }

    fun run(text: String): Evidence {
        val named = Words.split(text).filter { it in knownIds }.distinct()
        val sentence = tokens(named.fold(text) { acc, id -> acc.replace(wordRegex(id), " ") })
        val hits = (idHits(named) + entryHits(sentence) + sourceHits(sentence)).distinctBy { Triple(it.word, it.entry.kind, it.entry.id) }
        val components = hits.filter { it.entry.kind == Kind.COMPONENT }.map { it.entry.id }.distinct()
        val links = links(components)
        val pairs = unlinkedPairs(components, links)
        val flows = flows(hits, components)
        val rules = rules(components)
        val facts = facts(sentence).filter { it.id !in named }
        val matched = hits.flatMap { it.word.split(' ') }.toSet()
        val unrecognized = contentWords(sentence).filter { it !in matched }
        val ordered = hits.sortedWith(compareBy({ it.how }, { it.entry.id }, { it.word }))
        return Evidence(
            hits = ordered.take(MAX_HITS),
            links = links.take(MAX_LISTED),
            unlinkedPairs = pairs.take(MAX_LISTED),
            flows = flows.take(MAX_LISTED),
            rules = rules.take(MAX_LISTED),
            facts = namedFacts(named) + facts.take(MAX_FACTS),
            unrecognized = unrecognized.take(MAX_HITS),
            truncated =
                truncated(
                    hits.size to MAX_HITS,
                    links.size to MAX_LISTED,
                    pairs.size to MAX_LISTED,
                    flows.size to MAX_LISTED,
                    rules.size to MAX_LISTED,
                    facts.size to MAX_FACTS,
                    unrecognized.size to MAX_HITS,
                    names = NAMES,
                ),
        )
    }

    private fun truncated(
        vararg sizes: Pair<Int, Int>,
        names: List<String>,
    ): Map<String, Int> = names.zip(sizes.toList()).filter { (_, s) -> s.first > s.second }.associate { (name, s) -> name to s.first }

    /** Ein Wort aus Buchstaben, Ziffern, `_`, `.` und `-`. Eine Kennung darf nicht Teil einer längeren sein (`bsp-terminal` in `bsp-terminal-zugang`). */
    private fun wordRegex(id: String) = Regex("(?<![A-Za-z0-9_.-])" + Regex.escape(id) + "(?![A-Za-z0-9_-])")

    /** Alle Namen, Aliase und Kennungen, unter denen ein Eintrag im Satz stehen kann, als Wortfolgen. */
    private fun phrases(entry: ModelEntry): List<List<String>> =
        (listOfNotNull(entry.name) + entry.aliases + entry.id).map { tokens(it) }.filter { it.isNotEmpty() }.distinct()

    private fun idHits(ids: List<String>): List<Hit> =
        ids.flatMap { id ->
            data.modelEntries.filter { it.id == id }.map { Hit(id, How.ID, ref(it)) } +
                data.sources.filter { it.id == id }.map { Hit(id, How.ID, sourceRef(it.id)) }
        }

    private fun namedFacts(ids: List<String>): List<FactRef> =
        data.facts.filter { it.id in ids }.map { FactRef(it.id, it.source, it.statement.take(MAX_STATEMENT), 0, named = true) }

    private fun entryHits(sentence: List<String>): List<Hit> =
        searchable.flatMap { (entry, phrases) ->
            val ref = ref(entry)
            val exact = phrases.filter { contains(sentence, it) }.map { Hit(it.joinToString(" "), How.EXACT, ref) }
            val viaSynonym = synonymHits(sentence, phrases, ref)
            if (exact.isNotEmpty() || viaSynonym.isNotEmpty()) exact + viaSynonym else fuzzyHits(sentence, phrases, ref)
        }

    private fun synonymHits(
        sentence: List<String>,
        phrases: List<List<String>>,
        ref: EntryRef,
    ): List<Hit> =
        synonymPhrases
            .filter { (word, term) ->
                term in phrases && contains(sentence, word)
            }.map { (word, _) -> Hit(word.joinToString(" "), How.SYNONYM, ref) }

    /** Teile mehrteiliger Namen und Tippfehler. Nur Wörter ab [MIN_WORD] Zeichen. */
    private fun fuzzyHits(
        sentence: List<String>,
        phrases: List<List<String>>,
        ref: EntryRef,
    ): List<Hit> {
        val parts = phrases.flatMap { phrase -> phrase.filter { it.length >= MIN_WORD && it !in STOPWORDS } }.distinct()
        val candidates = sentence.filter { it !in STOPWORDS }.distinct()
        val part = candidates.filter { it in parts }.map { Hit(it, How.PART, ref) }
        val typo = candidates.filter { c -> c !in parts && parts.any { similar(c, it) } }.map { Hit(it, How.SIMILAR, ref) }
        return part + typo
    }

    private fun sourceHits(sentence: List<String>): List<Hit> =
        data.sources.flatMap { source ->
            listOf(source.id, source.title)
                .map { tokens(it) }
                .filter { it.isNotEmpty() && contains(sentence, it) }
                .map { Hit(it.joinToString(" "), How.EXACT, sourceRef(source.id)) }
        }

    private fun links(components: List<String>): List<Link> =
        data.connections.mapNotNull { c ->
            val a = c.a.component
            val b = c.b.component
            val both = a in components && b in components
            val one = components.size == 1 && (a in components || b in components)
            if (both || one) Link(ref(c), a, b, if (both) Ends.BOTH else Ends.ONE) else null
        }

    private fun unlinkedPairs(
        components: List<String>,
        links: List<Link>,
    ): List<List<String>> {
        val allPairs = components.flatMapIndexed { i, a -> components.drop(i + 1).map { b -> setOf(a, b) } }
        val linkedPairs = links.filter { it.ends == Ends.BOTH }.map { setOf(it.a, it.b) }
        return allPairs.filter { it !in linkedPairs }.map { it.toList() }
    }

    private fun flows(
        hits: List<Hit>,
        components: List<String>,
    ): List<EntryRef> {
        val byName = hits.filter { it.entry.kind == Kind.FLOW }.map { it.entry.id }.toSet()
        return data.flows
            .filter { f -> f.id in byName || (components.size >= 2 && components.all { c -> f.steps.any { it.from == c || it.to == c } }) }
            .map { ref(it) }
    }

    private fun rules(components: List<String>): List<EntryRef> =
        data.rules.filter { r -> r.subjects.isNotEmpty() && components.containsAll(r.subjects) }.map { ref(it) }

    /** Fakten, deren Aussage mindestens zwei Inhaltswörter des Satzes trifft (bei nur einem Inhaltswort reicht eines), beste zuerst. */
    private fun facts(sentence: List<String>): List<FactRef> {
        val words = contentWords(sentence)
        if (words.isEmpty()) return emptyList()
        val needed = minOf(MIN_FACT_WORDS, words.size)
        return factTokens
            .map { (f, tokens) ->
                FactRef(
                    f.id,
                    f.source,
                    f.statement.take(MAX_STATEMENT),
                    words.count { w ->
                        tokens.any { sameStem(it, w) }
                    },
                )
            }.filter { it.score >= needed }
            .sortedWith(compareByDescending<FactRef> { it.score }.thenBy { it.id })
    }

    /** Gleiches Wort oder Wortanfang (Mehrzahl, Beugung): das kürzere hat mindestens [MIN_WORD] Zeichen und [MIN_SHARE] der Länge des längeren. */
    private fun sameStem(
        a: String,
        b: String,
    ): Boolean {
        val (short, long) = if (a.length <= b.length) a to b else b to a
        return a == b || (short.length >= MIN_WORD - 1 && short.length >= long.length * MIN_SHARE && long.startsWith(short))
    }

    private fun contains(
        sentence: List<String>,
        phrase: List<String>,
    ) = phrase.isNotEmpty() && sentence.windowed(phrase.size).any { it == phrase }

    private fun ref(entry: ModelEntry): EntryRef {
        val kind =
            when (entry) {
                is Component -> Kind.COMPONENT
                is Connection -> Kind.CONNECTION
                is Flow -> Kind.FLOW
                is Rule -> Kind.RULE
            }
        return EntryRef(
            kind,
            entry.id,
            entry.name,
            entry.status,
            entry.basedOn.size,
            entry.basedOn
                .mapNotNull {
                    factSource[it]
                }.distinct()
                .sorted(),
        )
    }

    private fun sourceRef(id: String) =
        EntryRef(
            Kind.SOURCE,
            id,
            data.sources.first { it.id == id }.title,
            null,
            data.facts.count {
                it.source ==
                    id
            },
            listOf(id),
        )

    private companion object {
        const val MIN_SHARE = 0.7
        const val MIN_FACT_WORDS = 2
        const val MAX_FACTS = 5
        const val MAX_LISTED = 5
        const val MAX_HITS = 10
        const val MAX_STATEMENT = 300
        val NAMES = listOf("hits", "links", "unlinkedPairs", "flows", "rules", "facts", "unrecognized")
    }
}
