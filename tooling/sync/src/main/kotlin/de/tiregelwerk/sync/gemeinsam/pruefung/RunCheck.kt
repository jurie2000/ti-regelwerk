package de.tiregelwerk.sync.gemeinsam.pruefung

import com.fasterxml.jackson.core.JacksonException
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.extract.pruefung.extract
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.listAt
import de.tiregelwerk.sync.triage.pruefung.triage
import de.tiregelwerk.sync.verify.pruefung.verify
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
    /** Ergebnis des `lueckenpruefer` (Schritt `discover`). */
    internal const val SELECTION_REVIEW = "selection-review.yaml"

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
        val check = CheckContext(root, RunFiles.runDir(root, runId))
        when (step) {
            CheckStep.TRIAGE -> check.triage()
            CheckStep.EXTRACT -> check.extract()
            CheckStep.VERIFY -> check.verify(complete)
        }
        return check.out
    }
}

/** Gemeinsamer Zustand einer Prüfung: Meldungen und Lesehilfen für die Schritt-Prüfungen. */
internal class CheckContext(
    root: Path,
    val dir: Path,
) {
    val out = mutableListOf<String>()
    private val vocabFile = root.resolve("rules/vocabulary.yaml")

    /** Wie der Validator: Datenlint nur, wo Regeln liegen. */
    private val vocab by lazy { if (Files.exists(vocabFile)) Vocabulary.read(vocabFile) else null }

    private val cache = mutableMapOf<String, JsonNode?>()

    /** Wert aus einer Agent-Ausgabe für eine Meldung: ohne Steuerzeichen, gekürzt. */
    fun show(value: String?): String {
        val clean = value.toString().replace(UNPRINTABLE, " ")
        return if (clean.length <= MAX_SHOWN) clean else clean.take(MAX_SHOWN - 1) + "…"
    }

    fun candidates(): Map<String, JsonNode> {
        val result = linkedMapOf<String, JsonNode>()
        entries("candidates.yaml", "candidates").forEachIndexed { i, c ->
            val id = c.textValue("id")
            val name = id?.let { show(it) } ?: "Eintrag ${i + 1}"
            fields("candidates.yaml: $name", c, "id", "source", "section", "quote", "statement")
            if (id != null && result.put(id, c) != null) out += "candidates.yaml: Kandidat $name doppelt"
        }
        return result
    }

    fun notLocated(): Set<String> {
        if (!Files.exists(dir.resolve("located.yaml"))) return emptySet()
        return entries("located.yaml", "results")
            .filter { it.textValue("status") == "nicht_auffindbar" }
            .mapNotNull { it.textValue("candidate") }
            .toSet()
    }

    fun lint(
        at: String,
        statement: String?,
    ) {
        val words = vocab ?: return
        if (statement == null) return
        DataLint.statement(words, statement).forEach { out += "$at: statement $it" }
    }

    /** Pflichtfelder: nicht leerer Text. Eine unquotierte Zahl (`section: 4.10`) würde still zu `4.1`. */
    fun fields(
        at: String,
        node: JsonNode,
        vararg names: String,
    ) {
        names.filter { node.textValue(it) == null }.forEach { out += "$at: $it fehlt oder ist kein Text (in Anführungszeichen setzen)" }
    }

    /** Liste [key] in [name]; mit [optional] darf der Schlüssel fehlen. */
    fun entries(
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
    fun read(name: String): JsonNode? {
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

private const val MAX_SHOWN = 80

/** Nicht leerer Text unter [key]. */
internal fun JsonNode.textValue(key: String) = this[key]?.textValue()?.takeIf { it.isNotBlank() }
