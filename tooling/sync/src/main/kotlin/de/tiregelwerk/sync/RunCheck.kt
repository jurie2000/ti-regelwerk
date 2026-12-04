package de.tiregelwerk.sync

import com.fasterxml.jackson.core.JacksonException
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.RunFiles.list
import de.tiregelwerk.sync.RunFiles.listAt
import de.tiregelwerk.validate.DataLint
import de.tiregelwerk.validate.Vocabulary
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path

/** Agent-Schritte, deren Ausgabe `check` prüft. */
enum class CheckStep {
    TRIAGE,
    EXTRACT,
    VERIFY,
    ;

    val id = name.lowercase()

    companion object {
        fun of(id: String): CheckStep =
            requireNotNull(entries.firstOrNull { it.id == id }) {
                "Keine Prüfung für Schritt $id (erlaubt: ${entries.joinToString { it.id }})"
            }
    }
}

/** Zeichen, die in keiner Meldung stehen: Steuer- und Formatzeichen. */
internal val UNPRINTABLE = Regex("[\\p{Cc}\\p{Cf}]")

/**
 * `check`: prüft die Ausgabe eines Agent-Schritts (YAML lesbar, Pflichtfelder, erlaubte Werte) und wendet die
 * Textregeln des Datenlints schon auf die Aussagen der Kandidaten an. `scope`, `coverage` und `assign-ids` rufen
 * dieselbe Prüfung auf, bevor sie die Datei verwenden. Fehlt eine Eingabedatei, wirft die Prüfung
 * [NoSuchFileException].
 */
object RunCheck {
    private val CLASSES = setOf("beantwortet", "quelle_fehlt", "entscheidung")
    private const val MAX_SHOWN = 80

    /** Ergebnis des `lueckenpruefer` (Schritt `discover`). */
    internal const val SELECTION_REVIEW = "selection-review.yaml"

    /** Höchstlänge eines Grunds laut Skill `spec-sync-luecken`. */
    private const val MAX_GAP_REASON = 200

    /** Abschnittsnummer wie in `toc.yaml` (`4.2.1`, `Anhang A.1`). */
    private val SECTION = Regex("""\d+(?:\.\d+)*|Anhang [A-Z](?:\.\d+)*""")

    /** Höchstlänge eines Grunds laut Skill `spec-sync-extract`. */
    private const val MAX_REASON = 120

    /**
     * Wirft [IllegalArgumentException] mit allen Meldungen, eine je Zeile. Ohne [complete] darf in `verify` ein Urteil
     * fehlen (`assign-ids` vergibt dann keine ID).
     */
    fun requireValid(
        root: Path,
        runId: String,
        step: CheckStep,
        complete: Boolean = true,
    ) {
        val problems = problems(root, runId, step, complete)
        require(problems.isEmpty()) { problems.joinToString("\n") }
    }

    fun problems(
        root: Path,
        runId: String,
        step: CheckStep,
        complete: Boolean = true,
    ): List<String> {
        val check = Check(root, RunFiles.runDir(root, runId))
        when (step) {
            CheckStep.TRIAGE -> check.triage()
            CheckStep.EXTRACT -> check.extract()
            CheckStep.VERIFY -> check.verify(complete)
        }
        return check.out
    }

    /** Wert aus einer Agent-Ausgabe für eine Meldung: ohne Steuerzeichen, gekürzt. */
    private fun show(value: String?): String {
        val clean = value.toString().replace(UNPRINTABLE, " ")
        return if (clean.length <= MAX_SHOWN) clean else clean.take(MAX_SHOWN - 1) + "…"
    }

    private class Check(
        root: Path,
        private val dir: Path,
    ) {
        val out = mutableListOf<String>()
        private val vocabFile = root.resolve("rules/vocabulary.yaml")

        /** Wie der Validator: Datenlint nur, wo Regeln liegen. */
        private val vocab by lazy { if (Files.exists(vocabFile)) Vocabulary.read(vocabFile) else null }

        private val cache = mutableMapOf<String, JsonNode?>()

        fun triage() {
            val triage = read("triage.yaml") ?: return
            triageFields(triage)
            if (Files.exists(dir.resolve("selection.yaml"))) selection(triage.text("mode"))
        }

        private fun triageFields(triage: JsonNode) {
            if (triage.text("question") == null && triage.text("mode") !in MODES) {
                out += "triage.yaml: mode muss neu, spec oder korrektur sein (ist: ${show(triage.text("mode"))})"
            }
            listOf("keywords", "sourceHints", "ids")
                .filter { triage.hasNonNull(it) && !triage[it].isArray }
                .forEach { out += "triage.yaml: $it muss eine Liste sein" }
        }

        /**
         * Auswahl aus dem Katalog: jeder Treffer (`hit`) und jede Lücke des `lueckenpruefer` steht unter `selected` oder
         * `excluded`, je mit Grund. URLs aus der Auswahl werden nie wiederholt, nur bereinigte aus dem Katalog.
         * Im Modus `neu` mit Auswahl ist die Lückenprüfung Pflicht.
         */
        private fun selection(mode: String?) {
            val selected = entries("selection.yaml", "selected")
            val excluded = entries("selection.yaml", "excluded", optional = true)
            selected.forEachIndexed { i, s -> fields("selection.yaml: Eintrag ${i + 1}", s, "url", "reason") }
            excluded.forEachIndexed { i, s -> fields("selection.yaml: excluded ${i + 1}", s, "url", "reason") }
            val chosen = urls(selected)
            excluded.forEachIndexed { i, s ->
                if (s.text("url") != null && !s.urlOutside(chosen)) out += "selection.yaml: excluded ${i + 1} steht auch unter selected"
            }
            val covered = chosen + urls(excluded)
            val catalog = if (Files.exists(dir.resolve("catalog.yaml"))) entries("catalog.yaml", "entries") else null
            val listed = catalog?.let(::urls)
            excluded.forEachIndexed { i, s -> if (s.urlOutside(listed)) out += "selection.yaml: excluded ${i + 1}: URL nicht im Katalog" }
            catalog?.let { undecidedHits(it, covered) }
            when {
                Files.exists(dir.resolve(SELECTION_REVIEW)) -> gaps(covered, listed)
                mode == "neu" && selected.isNotEmpty() -> out += "$SELECTION_REVIEW fehlt: lueckenpruefer ist nicht gelaufen"
            }
        }

        private fun undecidedHits(
            catalog: List<JsonNode>,
            covered: Set<String>,
        ) = catalog
            .filter { it["hit"]?.asBoolean() == true && it.urlOutside(covered) }
            .mapNotNull { it.text("url")?.replace(UNPRINTABLE, " ") }
            .forEach { out += "selection.yaml: $it passt zum Auftrag, steht aber weder unter selected noch unter excluded" }

        /** Jede Lücke aus `selection-review.yaml` stammt aus dem Katalog, hat einen kurzen Grund und ist entschieden. */
        private fun gaps(
            covered: Set<String>,
            listed: Set<String>?,
        ) {
            entries(SELECTION_REVIEW, "gaps").forEachIndexed { i, g ->
                val at = "$SELECTION_REVIEW: Lücke ${i + 1}"
                fields(at, g, "url", "reason")
                if ((g.text("reason")?.length ?: 0) > MAX_GAP_REASON) out += "$at: reason länger als $MAX_GAP_REASON Zeichen"
                when {
                    g.urlOutside(listed) -> out += "$at: URL nicht im Katalog"
                    g.urlOutside(covered) -> out += "$at: steht weder unter selected noch unter excluded"
                }
            }
        }

        private fun urls(nodes: List<JsonNode>) = nodes.mapNotNull { it.text("url") }.map(Catalog::norm).toSet()

        /** `true`, wenn es [set] gibt, die URL gesetzt ist und nicht darin steht. */
        private fun JsonNode.urlOutside(set: Set<String>?) = set != null && text("url")?.let { Catalog.norm(it) !in set } == true

        fun extract() {
            candidates().forEach { (id, c) -> lint("candidates.yaml: ${show(id)}", c.text("statement")) }
            coverage()
        }

        private fun coverage() {
            val coverage = read("coverage.yaml") ?: return
            val read = entries("coverage.yaml", "read")
            read.forEachIndexed { i, r -> fields("coverage.yaml: read ${i + 1}", r, "source", "section") }
            val distinct = read.map { it.text("source") to it.text("section") }.distinct().size
            if (distinct > Packages.MAX_SECTIONS) {
                out += "coverage.yaml: $distinct Abschnitte gelesen, höchstens ${Packages.MAX_SECTIONS} je Paket"
            }
            otherPackageReads(read)
            // `rejected` darf leer sein; ohne Grund meldet `coverage`.
            if (coverage.hasNonNull("rejected") && !coverage["rejected"].isArray) out += "coverage.yaml: rejected muss eine Liste sein"
            coverage.list("rejected").forEachIndexed { i, r -> fields("coverage.yaml: rejected ${i + 1}", r, "id") }
            if (coverage.hasNonNull("rejectedText") && !coverage["rejectedText"].isArray) {
                out += "coverage.yaml: rejectedText muss eine Liste sein"
            }
            coverage.list("rejectedText").forEachIndexed { i, r -> rejectedText("coverage.yaml: rejectedText ${i + 1}", r) }
        }

        /** Werte gehen in Haltepunkt-Notiz und PR-Text, darum Format und Länge prüfen und sie nie wiederholen. */
        private fun rejectedText(
            at: String,
            r: JsonNode,
        ) {
            fields(at, r, "source", "section")
            if (r.text("source")?.let(RunFiles.SOURCE_ID::matches) == false) out += "$at: source ist keine gültige Quellen-ID"
            if (r.text("section")?.let(SECTION::matches) == false) out += "$at: section ist keine Abschnittsnummer"
            if ((r.text("reason")?.length ?: 0) > MAX_REASON) out += "$at: reason länger als $MAX_REASON Zeichen"
        }

        /** Gelesene Abschnitte, die laut `packages.yaml` zu einem anderen Paket gehören, bearbeitet ein Folgelauf. */
        private fun otherPackageReads(read: List<JsonNode>) {
            val current = Packages.current(dir) ?: return
            val owner =
                Packages
                    .packages(dir)
                    .flatMap { p ->
                        p.list("sections").map { (it.text("source") to it.text("section")) to p["number"]?.asInt() }
                    }.toMap()
            read.forEachIndexed { i, r ->
                val other = owner[r.text("source") to r.text("section")]
                if (other != null && other != current) out += "coverage.yaml: read ${i + 1} gehört zu Paket $other, nicht zu Paket $current"
            }
        }

        fun verify(complete: Boolean) {
            // Ohne lesbare Eingaben wäre jede weitere Meldung nur eine Folge davon.
            if (read("candidates.yaml") == null || read("verified.yaml") == null) return
            val candidates = candidates()
            val judged = judgements(candidates)
            if (complete) unjudged(candidates.keys - judged)
        }

        /** Prüft jedes Urteil und liefert die beurteilten Kandidaten. */
        private fun judgements(candidates: Map<String, JsonNode>): Set<String> {
            val judged = mutableSetOf<String>()
            for (v in entries("verified.yaml", "verified")) {
                val id = v.text("candidate")
                if (id == null) {
                    out += "verified.yaml: Eintrag ohne candidate"
                    continue
                }
                val at = "verified.yaml: ${show(id)}"
                if (!judged.add(id)) out += "$at doppelt"
                if (id !in candidates) out += "$at steht nicht in candidates.yaml"
                judgement(at, v, candidates[id])
            }
            return judged
        }

        private fun unjudged(open: Set<String>) {
            if (open.isEmpty()) return
            val missing = open - notLocated()
            if (missing.isNotEmpty()) out += "verified.yaml: ohne Urteil: ${missing.joinToString { show(it) }}"
        }

        private fun judgement(
            at: String,
            v: JsonNode,
            candidate: JsonNode?,
        ) {
            fields(at, v, "verdict", "reason")
            questions(at, v)
            val verdict = v.text("verdict") ?: return
            if (verdict !in Verdicts.ALL) out += "$at: unbekanntes verdict ${show(verdict)} (erlaubt: ${Verdicts.ALL.joinToString()})"
            if (verdict == "teilweise") fields(at, v, "suggestedStatement")
            if (verdict in Verdicts.KEPT) {
                lint(at, Verdicts.adoptedStatement(verdict, candidate?.text("statement"), v.text("suggestedStatement")))
            }
        }

        private fun questions(
            at: String,
            v: JsonNode,
        ) {
            if (v.hasNonNull("questions") && !v["questions"].isArray) out += "$at: questions muss eine Liste sein"
            v.list("questions").filter { it.text("class") !in CLASSES }.forEach {
                out += "$at: questions.class muss ${CLASSES.joinToString()} sein (ist: ${show(it.text("class"))})"
            }
        }

        private fun candidates(): Map<String, JsonNode> {
            val result = linkedMapOf<String, JsonNode>()
            entries("candidates.yaml", "candidates").forEachIndexed { i, c ->
                val id = c.text("id")
                val name = id?.let { show(it) } ?: "Eintrag ${i + 1}"
                fields("candidates.yaml: $name", c, "id", "source", "section", "quote", "statement")
                if (id != null && result.put(id, c) != null) out += "candidates.yaml: Kandidat $name doppelt"
            }
            return result
        }

        private fun notLocated(): Set<String> {
            if (!Files.exists(dir.resolve("located.yaml"))) return emptySet()
            return entries("located.yaml", "results")
                .filter { it.text("status") == "nicht_auffindbar" }
                .mapNotNull { it.text("candidate") }
                .toSet()
        }

        private fun lint(
            at: String,
            statement: String?,
        ) {
            val words = vocab ?: return
            if (statement == null) return
            DataLint.statement(words, statement).forEach { out += "$at: statement $it" }
        }

        /** Pflichtfelder: nicht leerer Text. Eine unquotierte Zahl (`section: 4.10`) würde still zu `4.1`. */
        private fun fields(
            at: String,
            node: JsonNode,
            vararg names: String,
        ) {
            names.filter { node.text(it) == null }.forEach { out += "$at: $it fehlt oder ist kein Text (in Anführungszeichen setzen)" }
        }

        private fun JsonNode.text(key: String) = this[key]?.textValue()?.takeIf { it.isNotBlank() }

        /** Liste [key] in [name]; mit [optional] darf der Schlüssel fehlen. */
        private fun entries(
            name: String,
            key: String,
            optional: Boolean = false,
        ): List<JsonNode> {
            val tree = read(name) ?: return emptyList()
            if (optional && !tree.hasNonNull(key)) return emptyList()
            val list = tree.listAt(key)
            if (list == null) out += "$name: Liste `$key` fehlt"
            return list.orEmpty()
        }

        /** Inhalt der Datei, je Lauf der Prüfung einmal gelesen und gemeldet; `null`, wenn leer oder kein gültiges YAML. */
        private fun read(name: String): JsonNode? {
            if (name !in cache) cache[name] = parse(name)
            return cache[name]
        }

        private fun parse(name: String): JsonNode? {
            val file = dir.resolve(name)
            if (!Files.exists(file)) throw NoSuchFileException(file.toString())
            return try {
                singleDocument(name, file)
            } catch (e: JacksonException) {
                val reason = e.originalMessage.lineSequence().first()
                out += "$name: kein gültiges YAML (Zeile ${e.location?.lineNr}): ${show(reason)}"
                null
            }
        }

        private fun singleDocument(
            name: String,
            file: Path,
        ): JsonNode? {
            val reader = RunFiles.yaml.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            RunFiles.yaml.factory.createParser(file.toFile()).use { parser ->
                val first: JsonNode? = reader.readTree(parser)
                if (first == null || first.isMissingNode || first.isNull) {
                    out += "$name: leer"
                    return null
                }
                // readTree allein liest nur das erste Dokument; alles dahinter ginge still verloren.
                if (parser.nextToken() != null) out += "$name: mehr als ein YAML-Dokument"
                return first
            }
        }
    }
}
