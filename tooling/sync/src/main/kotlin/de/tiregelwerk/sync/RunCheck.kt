package de.tiregelwerk.sync

import com.fasterxml.jackson.core.JacksonException
import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.validate.DataLint
import de.tiregelwerk.validate.Vocabulary
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path

/**
 * `check`: prüft die Ausgabe eines Agent-Schritts (YAML lesbar, Pflichtfelder, erlaubte Werte) und wendet die
 * Textregeln des Datenlints schon auf die Aussagen der Kandidaten an. `scope`, `coverage` und `assign-ids` rufen
 * dieselbe Prüfung auf, bevor sie die Datei verwenden.
 */
object RunCheck {
    val STEPS = listOf("triage", "extract", "verify")
    private val MODES = setOf("neu", "spec", "korrektur")
    private val KEPT = setOf("belegt", "teilweise")
    private val VERDICTS = KEPT + setOf("nicht_belegt", "widersprüchlich", "nicht_auffindbar")
    private val CLASSES = setOf("beantwortet", "quelle_fehlt", "entscheidung")

    /**
     * Wirft [IllegalArgumentException] mit allen Meldungen, eine je Zeile. Ohne [complete] darf in `verify` ein Urteil
     * fehlen (`assign-ids` vergibt dann keine ID).
     */
    fun require(
        root: Path,
        runId: String,
        step: String,
        complete: Boolean = true,
    ) {
        val problems = problems(root, runId, step, complete)
        require(problems.isEmpty()) { problems.joinToString("\n") }
    }

    fun problems(
        root: Path,
        runId: String,
        step: String,
        complete: Boolean = true,
    ): List<String> {
        require(step in STEPS) { "Keine Prüfung für Schritt $step (erlaubt: ${STEPS.joinToString()})" }
        val check = Check(root, RunFiles.runDir(root, runId))
        when (step) {
            "triage" -> check.triage()
            "extract" -> check.extract()
            else -> check.verify(complete)
        }
        return check.out
    }

    private class Check(
        root: Path,
        private val dir: Path,
    ) {
        val out = mutableListOf<String>()
        private val vocabFile = root.resolve("rules/vocabulary.yaml")

        /** Wie der Validator: Datenlint nur, wo Regeln liegen. */
        private val vocab by lazy { if (Files.exists(vocabFile)) Vocabulary.read(vocabFile) else null }

        fun triage() {
            val triage = read("triage.yaml") ?: return
            if (triage.text("question") == null && triage.text("mode") !in MODES) {
                out += "triage.yaml: mode muss neu, spec oder korrektur sein (ist: ${triage.text("mode")})"
            }
            listOf("keywords", "sourceHints", "ids")
                .filter { triage.hasNonNull(it) && !triage[it].isArray }
                .forEach { out += "triage.yaml: $it muss eine Liste sein" }
            if (!Files.exists(dir.resolve("selection.yaml"))) return
            entries("selection.yaml", "selected").forEachIndexed { i, s -> fields("selection.yaml: Eintrag ${i + 1}", s, "url") }
        }

        fun extract() {
            candidates().forEach { (id, c) -> lint("candidates.yaml: $id", c.text("statement")) }
            if (!Files.exists(dir.resolve("coverage.yaml"))) {
                out += "coverage.yaml: fehlt"
                return
            }
            entries("coverage.yaml", "read").forEachIndexed { i, r ->
                fields("coverage.yaml: read ${i + 1}", r, "source", "section")
            }
            // `rejected` darf leer sein; ohne Grund meldet `coverage`.
            val rejected = read("coverage.yaml")?.get("rejected") ?: return
            rejected.forEachIndexed { i, r -> fields("coverage.yaml: rejected ${i + 1}", r, "id") }
        }

        fun verify(complete: Boolean) {
            val candidates = candidates()
            val judged = mutableSetOf<String>()
            for (v in entries("verified.yaml", "verified")) {
                val id = v.text("candidate")
                if (id == null) {
                    out += "verified.yaml: Eintrag ohne candidate"
                    continue
                }
                val at = "verified.yaml: $id"
                if (!judged.add(id)) out += "$at doppelt"
                if (id !in candidates) out += "$at steht nicht in candidates.yaml"
                judgement(at, v, candidates[id])
            }
            val missing = if (complete) candidates.keys - judged - notLocated() else emptySet()
            if (missing.isNotEmpty()) out += "verified.yaml: ohne Urteil: ${missing.joinToString()}"
        }

        private fun judgement(
            at: String,
            v: JsonNode,
            candidate: JsonNode?,
        ) {
            fields(at, v, "verdict", "reason")
            val verdict = v.text("verdict") ?: return
            if (verdict !in VERDICTS) out += "$at: unbekanntes verdict $verdict (erlaubt: ${VERDICTS.joinToString()})"
            if (verdict == "teilweise") fields(at, v, "suggestedStatement")
            if (verdict in KEPT) {
                val replaced = v.text("suggestedStatement").takeIf { verdict == "teilweise" }
                lint(at, replaced ?: candidate?.text("statement"))
            }
            if (v.hasNonNull("questions") && !v["questions"].isArray) out += "$at: questions muss eine Liste sein"
            v["questions"]?.filter { it.text("class") !in CLASSES }?.forEach {
                out += "$at: questions.class muss ${CLASSES.joinToString()} sein (ist: ${it.text("class")})"
            }
        }

        private fun candidates(): Map<String, JsonNode> {
            val result = linkedMapOf<String, JsonNode>()
            entries("candidates.yaml", "candidates").forEachIndexed { i, c ->
                val id = c.text("id")
                fields("candidates.yaml: ${id ?: "Eintrag ${i + 1}"}", c, "id", "source", "section", "quote", "statement")
                if (id != null && result.put(id, c) != null) out += "candidates.yaml: Kandidat $id doppelt"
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

        /** Liste als ganze Datei oder unter [key]. */
        private fun entries(
            name: String,
            key: String,
        ): List<JsonNode> {
            val tree = read(name) ?: return emptyList()
            val list = if (tree.isArray) tree else tree[key]
            if (list == null || !list.isArray) {
                out += "$name: Liste `$key` fehlt"
                return emptyList()
            }
            return list.toList()
        }

        private val cache = mutableMapOf<String, JsonNode?>()

        private fun read(name: String): JsonNode? =
            cache.getOrPut(name) {
                val file = dir.resolve(name)
                // Fehlende Eingabe ist wie in den Werkzeugen ein Lesefehler (Exit 3).
                if (!Files.exists(file)) throw NoSuchFileException(file.toString())
                try {
                    // readTree allein liest nur das erste Dokument; alles dahinter ginge still verloren.
                    RunFiles.yaml.factory.createParser(file.toFile()).use { parser ->
                        val first = RunFiles.yaml.readTree<JsonNode>(parser)
                        if (parser.nextToken() != null) out += "$name: mehr als ein YAML-Dokument"
                        first
                    }
                } catch (e: JacksonException) {
                    out += "$name: kein gültiges YAML (Zeile ${e.location?.lineNr}): ${e.originalMessage.lineSequence().first()}"
                    null
                } catch (e: RuntimeException) {
                    out += "$name: kein gültiges YAML: ${e.message?.lineSequence()?.first()}"
                    null
                }
            }
    }
}
