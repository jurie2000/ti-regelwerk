package de.tiregelwerk.sync.gemeinsam.pruefung

import com.fasterxml.jackson.core.JacksonException
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.listAt
import de.tiregelwerk.validate.DataLint
import de.tiregelwerk.validate.Vocabulary
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path

/** Zeichen, die in keiner Meldung stehen: Steuer- und Formatzeichen. */
internal val UNPRINTABLE = Regex("[\\p{Cc}\\p{Cf}]")

/** Führt [check] für den Lauf aus und liefert die Meldungen. */
internal fun checkProblems(
    root: Path,
    runId: String,
    check: CheckContext.() -> Unit,
): List<String> = CheckContext(root, RunFiles.runDir(root, runId)).apply(check).out

/** Wirft [IllegalArgumentException] mit allen Meldungen von [check], eine je Zeile. */
internal fun requireCheck(
    root: Path,
    runId: String,
    check: CheckContext.() -> Unit,
) {
    val problems = checkProblems(root, runId, check)
    require(problems.isEmpty()) { problems.joinToString("\n") }
}

/** Gemeinsamer Zustand einer Prüfung: Meldungen und Lesehilfen für die Schritt-Prüfungen. */
internal class CheckContext(
    val root: Path,
    val dir: Path,
) {
    val out = mutableListOf<String>()
    private val vocabFile = root.resolve("rules/vocabulary.yaml")

    /** Wie der Validator: Datenlint nur, wo Regeln liegen. */
    private val vocab by lazy { if (Files.exists(vocabFile)) Vocabulary.read(vocabFile) else null }

    private val cache = mutableMapOf<String, JsonNode?>()

    /** Wert aus einer Agent-Ausgabe für eine Meldung: ohne Steuerzeichen, gekürzt. */
    fun show(value: String?): String = shown(value)

    fun candidates(): Map<String, JsonNode> {
        val result = linkedMapOf<String, JsonNode>()
        entries("candidates.yaml", "candidates").forEachIndexed { i, c ->
            val id = c.textAt("id")
            val name = id?.let { show(it) } ?: "Eintrag ${i + 1}"
            fields("candidates.yaml: $name", c, "id", "source", "section", "quote", "statement")
            if (id != null && result.put(id, c) != null) out += "candidates.yaml: Kandidat $name doppelt"
        }
        return result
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
        names.filter { node.textAt(it) == null }.forEach { out += "$at: $it fehlt oder ist kein Text (in Anführungszeichen setzen)" }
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

/** Wert aus einer Eingabe für eine Meldung: ohne Steuerzeichen, auf [MAX_SHOWN] Zeichen gekürzt. */
internal fun shown(value: String?): String {
    val clean = value.toString().replace(UNPRINTABLE, " ")
    return if (clean.length <= MAX_SHOWN) clean else clean.take(MAX_SHOWN - 1) + "…"
}

/** Nicht leerer Text unter [key]. */
internal fun JsonNode.textAt(key: String) = this[key]?.textValue()?.takeIf { it.isNotBlank() }
