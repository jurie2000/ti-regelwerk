package de.tiregelwerk.validate

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.model.CatalogLoader
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.relativeTo

/**
 * Datenlint: prüft die mit [Lint] markierten Regeln aus `rules/daten.md` gegen `data/`,
 * mit Wortschatz aus `rules/vocabulary.yaml`. Arbeitet auf dem rohen YAML, weil Reihenfolge, `null` und Flow-Stil beim
 * Mappen in Modellklassen verloren gehen. `archive/` wird nicht geprüft (abgeschlossene Stände).
 */
object DataLint {
    private val common = listOf("basedOn", "status", "validFrom", "validUntil", "revision", "lastChange", "previous")

    /** Feldreihenfolge je Art (`rules/daten.md`, Tabellen). */
    private val order =
        mapOf(
            "components" to listOf("id", "name", "kind", "summary", "description", "aliases") + common,
            "connections" to listOf("id", "a", "b", "protocol", "summary", "description") + common,
            "flows" to listOf("id", "name", "summary", "description", "steps") + common,
            "rules" to listOf("id", "kind", "summary", "description", "subjects") + common,
            "facts" to listOf("id", "source", "section", "statement", "status", "locator", "revision", "lastChange"),
            "sources" to
                listOf("id", "factPrefix", "title", "url", "version", "retrieved", "sha256", "deadlines", "revision", "lastChange"),
        )
    private val stepOrder = listOf("n", "from", "to", "via", "message", "basedOn")
    private val articles = setOf("Der", "Die", "Das", "Ein", "Eine", "Einen", "Einem", "Einer")
    private val flowMap = Regex("""^\s*(?:-\s+)?(lastChange|a|b):\s*$""")
    private val flowList = Regex("""^\s*(?:-\s+)?(aliases|basedOn|subjects):\s*(?:#.*)?$""")
    private val blockList = Regex("""^\s*(?:-\s+)?(steps|previous|deadlines):\s*\[""")

    /** Prüft `data/` unter [root]; liest den Wortschatz aus [rulesDir]. */
    fun check(
        root: Path,
        rulesDir: Path = root.resolve("rules"),
    ): List<Finding> {
        val vocabFile = rulesDir.resolve("vocabulary.yaml")
        val vocab =
            try {
                Vocabulary.read(vocabFile)
            } catch (e: Exception) {
                return listOf(Finding(vocabFile.toString(), "$", "Wortschatz nicht lesbar: ${e.message?.lineSequence()?.first()}"))
            }
        val out = mutableListOf<Finding>()
        val data = root.resolve("data")
        for ((dir, fields) in order) {
            files(data, dir).forEach { file -> lintFile(root, file, dir, fields, vocab, out) }
        }
        return out
    }

    internal const val MAX_STATEMENT = 300

    /** Regeln für eine Fakt-Aussage, auch auf Kandidaten eines Pflege-Laufs anwendbar. */
    fun statement(
        vocab: Vocabulary,
        s: String,
    ): List<String> =
        sentence(vocab, s) +
            keywordProblems(vocab, s) +
            vocab.violations(s) +
            listOfNotNull("länger als $MAX_STATEMENT Zeichen".takeIf { s.length > MAX_STATEMENT })

    private fun keywordProblems(
        vocab: Vocabulary,
        s: String,
    ) = vocab.keywords(s).map { "Schlüsselwort '$it' der Spec in Großbuchstaben, in eigenen Worten formulieren" }

    private fun sentence(
        vocab: Vocabulary,
        s: String,
    ): List<String> =
        listOfNotNull(
            "muss mit Punkt enden".takeIf { !s.trimEnd().endsWith(".") },
            vocab.badStart(s)?.let { "verbotener Anfang '$it' (nicht ohne Kontext verständlich)" },
        )

    private fun files(
        data: Path,
        dir: String,
    ): List<Path> {
        val base = if (dir in setOf("facts", "sources")) data.resolve(dir) else data.resolve("model").resolve(dir)
        if (!base.isDirectory()) return emptyList()
        return Files.list(base).use { s -> s.filter { it.extension == "yaml" }.sorted().toList() }
    }

    private fun lintFile(
        root: Path,
        file: Path,
        dir: String,
        fields: List<String>,
        vocab: Vocabulary,
        out: MutableList<Finding>,
    ) {
        val name = file.relativeTo(root).toString()
        val text = Files.readString(file)
        val tree =
            runCatching { CatalogLoader.yaml.readTree(text) }.getOrNull()
                ?: return // Lesefehler meldet der Validator
        style(name, text, out)
        val nodes = if (tree.isArray) tree.toList() else listOf(tree)
        nodes.forEach { node ->
            val f = { field: String, msg: String -> out += Finding(name, field, msg) }
            orderAndEmpty(node, fields, "", f)
            node.path("steps").forEachIndexed { n, s -> orderAndEmpty(s, stepOrder, "steps[$n].", f) }
            node.path("previous").forEachIndexed { n, p -> orderAndEmpty(p, previousOrder(fields), "previous[$n].", f) }
            Texts(node, dir, vocab, f).check()
            Ids(node, dir, vocab, f).check()
        }
    }

    /** `previous`: erst `validFrom`, `validUntil`, dann geänderte Felder in Reihenfolge der Art, zuletzt `basedOn`, `status`. */
    private fun previousOrder(fields: List<String>) =
        listOf("validFrom", "validUntil") + (fields - setOf("validFrom", "validUntil", "basedOn", "status")) + listOf("basedOn", "status")

    private fun orderAndEmpty(
        node: JsonNode,
        expected: List<String>,
        prefix: String,
        f: (String, String) -> Unit,
    ) {
        val keys = node.fieldNames().asSequence().toList()
        val known = keys.filter { it in expected }
        if (known != known.sortedBy { expected.indexOf(it) }) {
            f(
                prefix.ifEmpty {
                    "$"
                },
                "Felder in falscher Reihenfolge: ${known.joinToString()} (erwartet: ${expected.filter { it in known }.joinToString()})",
            )
        }
        keys.forEach { k ->
            val v = node.path(k)
            if (v.isNull || (v.isArray && v.isEmpty)) f("$prefix$k", "leeres optionales Feld weglassen (kein null, keine leere Liste)")
        }
    }

    private fun style(
        name: String,
        text: String,
        out: MutableList<Finding>,
    ) {
        text.lines().forEachIndexed { n, line ->
            flowMap.find(line)?.let { out += Finding(name, it.groupValues[1], "als Flow-Map in einer Zeile schreiben (Zeile ${n + 1})") }
            flowList.find(line)?.let { out += Finding(name, it.groupValues[1], "als Flow-Liste in einer Zeile schreiben (Zeile ${n + 1})") }
            blockList.find(line)?.let { out += Finding(name, it.groupValues[1], "als Block-Liste schreiben (Zeile ${n + 1})") }
        }
    }

    /** Formeln und Wortschatz für `name`, `summary`, `statement`, `description`, `lastChange.note`. */
    private class Texts(
        val node: JsonNode,
        val dir: String,
        val vocab: Vocabulary,
        val f: (String, String) -> Unit,
    ) {
        fun check() {
            val summaries =
                listOf("summary" to node.path("summary")) +
                    node.path("previous").mapIndexed { n, p -> "previous[$n].summary" to p.path("summary") }
            summaries.filter { it.second.isTextual }.forEach { (field, v) -> sentence(field, v.asText()) }
            node
                .path("statement")
                .takeIf { it.isTextual }
                ?.asText()
                ?.let { statement(it) }
            if (dir == "components") componentSummary()
            if (dir == "connections") connectionSummary()
            texts().forEach { (field, t) -> vocab.violations(t).forEach { f(field, it) } }
        }

        private fun sentence(
            field: String,
            s: String,
        ) {
            DataLint.sentence(vocab, s).forEach { f(field, it) }
        }

        private fun statement(s: String) {
            sentence("statement", s)
            keywordProblems(vocab, s).forEach { f("statement", it) }
        }

        private fun componentSummary() {
            val s = node.path("summary").asText()
            val first = s.substringBefore(' ')
            val name = node.path("name").asText()
            when {
                first.firstOrNull()?.isUpperCase() != true -> f("summary", "muss mit großgeschriebenem Verb beginnen")
                first in articles -> f("summary", "beginnt mit Artikel '$first', erwartet Verb (Formel: <Verb> <Objekt> …)")
                name.isNotEmpty() && s.startsWith(name) -> f("summary", "beginnt mit dem Namen der Komponente, erwartet Verb")
            }
        }

        private fun connectionSummary() {
            val protocol = node.path("protocol").asText()
            if (protocol.isNotEmpty() && protocol !in node.path("summary").asText()) f("summary", "muss das Protokoll '$protocol' nennen")
        }

        private fun texts(): List<Pair<String, String>> {
            val direct = listOf("name", "summary", "statement", "description").map { it to node.path(it) }
            val note = "lastChange.note" to node.path("lastChange").path("note")
            val old = node.path("previous").mapIndexed { n, p -> "previous[$n].summary" to p.path("summary") }
            return (direct + note + old).filter { it.second.isTextual }.map { it.first to it.second.asText() }
        }
    }

    /** ID-Muster je Art (`rules/daten.md`, Abschnitte „name und id“ und „id“). */
    private class Ids(
        val node: JsonNode,
        val dir: String,
        val vocab: Vocabulary,
        val f: (String, String) -> Unit,
    ) {
        fun check() {
            val id = node.path("id").asText()
            if (id in vocab.legacyIds) return
            when (dir) {
                "components", "flows" ->
                    kebab(node.path("name").asText()).let {
                        if (id !=
                            it
                        ) {
                            f("id", "muss '$it' sein (Kebab-Case des name)")
                        }
                    }
                "connections" -> {
                    val expected = "${node.path("a").path("component").asText()}-${node.path("b").path("component").asText()}"
                    if (id != expected) f("id", "muss '$expected' sein (<id von a>-<id von b>)")
                }
                "rules" -> rule(id)
            }
        }

        private fun rule(id: String) {
            val first = node.path("subjects").path(0).asText()
            val rest = id.removePrefix("$first-")
            if (!id.startsWith("$first-") || rest.split('-').size !in 2..4) {
                f("id", "muss mit '$first-' beginnen, danach 2 bis 4 Wörter")
            }
        }
    }

    /** Kebab-Case nach `rules/daten.md`: ä/ö/ü zu ae/oe/ue, ß zu ss, sonst nur a-z0-9 und einzelne `-`. */
    fun kebab(name: String): String =
        name
            .lowercase()
            .replace("ä", "ae")
            .replace("ö", "oe")
            .replace("ü", "ue")
            .replace("ß", "ss")
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
}

/** Wortschatz aus `rules/vocabulary.yaml`. */
class Vocabulary(
    private val forbidden: List<Pair<String, Regex>>,
    private val aliasOnly: List<Pair<String, Regex>>,
    private val words: List<Pair<String, Regex>>,
    private val keywords: List<Pair<String, Regex>>,
    private val starts: List<String>,
    private val exceptions: List<String>,
    val legacyIds: Set<String>,
    /** Abkürzungen und verbotene Wörter, je mit dem Begriff, für den sie stehen (Wort, Begriff). */
    val synonyms: List<Pair<String, String>> = emptyList(),
) {
    fun violations(text: String): List<String> {
        val t = exceptions.fold(text) { acc, e -> acc.replace(e, " ") }
        return forbidden.filter { it.second.containsMatchIn(t) }.map { "verbotenes Synonym '${it.first}', Begriff der gematik verwenden" } +
            aliasOnly.filter { it.second.containsMatchIn(t) }.map { "Abkürzung '${it.first}' nur in aliases, im Text den name verwenden" } +
            words.filter { it.second.containsMatchIn(t) }.map { "verbotenes Wort '${it.first}'" } +
            sectionRef.findAll(t).map { "Abschnittsverweis '${it.value}' im Text, die Fundstelle gehört in section" }.toList()
    }

    fun keywords(text: String) = keywords.filter { it.second.containsMatchIn(text) }.map { it.first }

    fun badStart(text: String) = starts.firstOrNull { text.startsWith(it) && text.getOrNull(it.length)?.isLetter() != true }

    companion object {
        private const val SUFFIX = "(?:e|em|en|er|es|n|s)?"

        /**
         * Verweis auf Kapitel oder Abschnitt der Quelle (`rules/daten.md`, „statement“): „Kapitel 6.1“, „Abschnitt 3“,
         * „Kap. A.1“, „Anhang A.1“. Ohne Nummer („Abschnitt eins“) und als Wortteil („Unterabschnitt 3“) zählt es nicht.
         */
        private val sectionRef =
            Regex(
                """(?<![\p{L}\p{N}])(?:(?:Kapitel|Kap\.|Abschnitt|Abschn\.)\s*(?:\d+|[A-Z]\.\d+)(?:\.\d+)*|Anhang\s+[A-Z]\.\d+(?:\.\d+)*)""",
                RegexOption.IGNORE_CASE,
            )

        private fun word(
            w: String,
            ignoreCase: Boolean,
            suffix: Boolean = true,
        ): Regex {
            val opts = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
            // Ganzes Wort; Teile von Bezeichnern wie `ShS.KT.AUT`, `PIN-KT` oder `gemSpec_KT` zählen nicht, ein Satzpunkt danach schon.
            return Regex(
                "(?<![\\p{L}\\p{N}._-])" + Regex.escape(w) + (if (suffix) SUFFIX else "") + "(?![\\p{L}\\p{N}_-]|\\.[\\p{L}\\p{N}])",
                opts,
            )
        }

        fun read(file: Path): Vocabulary {
            require(file.exists()) { "fehlt: $file" }
            val v = CatalogLoader.yaml.readTree(file.toFile())
            val terms = v.path("terms").toList()
            require(terms.all { it.path("term").isTextual }) { "$file: jeder Eintrag unter terms braucht ein Feld term" }

            fun list(n: JsonNode) = n.map { it.asText() }
            val words =
                v
                    .path("forbiddenWords")
                    .fields()
                    .asSequence()
                    .flatMap { list(it.value) }
                    .toList()
            return Vocabulary(
                forbidden = terms.flatMap { list(it.path("forbidden")) }.map { it to word(it, false) },
                aliasOnly = terms.flatMap { list(it.path("aliasOnly")) }.map { it to word(it, false, suffix = false) },
                words = words.map { it to word(it, true, suffix = false) },
                keywords = list(v.path("forbiddenKeywords")).map { it to word(it, false, suffix = false) },
                starts = list(v.path("forbiddenStarts")),
                exceptions = terms.flatMap { list(it.path("exceptions")) },
                legacyIds = list(v.path("legacyIds")).toSet(),
                synonyms =
                    terms.flatMap { t ->
                        (list(t.path("aliasOnly")) + list(t.path("forbidden"))).map { it to t.path("term").asText() }
                    },
            )
        }
    }
}
