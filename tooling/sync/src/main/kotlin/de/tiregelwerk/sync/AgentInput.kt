package de.tiregelwerk.sync

import com.fasterxml.jackson.module.kotlin.convertValue
import com.fasterxml.jackson.module.kotlin.readValue
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/** Eintrag in `verify-input.yaml`. Nur diese Felder: nie `note` oder `confidence` des `extractor` bzw. von `locate`. */
data class VerifyInput(
    val id: String,
    val source: String,
    val section: String,
    val quote: String,
    val statement: String?,
    val status: String,
    val reason: String?,
    val locator: Locator?,
)

/** Abschnitt in `extract-input.yaml`, dessen Titel oder Anforderungstitel ein Stichwort aus `triage.yaml` enthält. */
data class SectionInput(
    val source: String,
    val section: String,
    val file: String,
    val title: String,
    val requirements: Int,
)

/**
 * `agent-input`: erzeugt den Auftrag an einen Agenten samt Eingabedatei, damit jeder Lauf dieselbe Eingabe bekommt.
 * Die Ausgabe enthält nur Pfade, Lauf-ID und Modus, nie Texte aus Quellen (diese stehen in den Dateien).
 */
object AgentInput {
    val AGENTS = listOf("extractor", "gegenpruefer", "bearbeiter", "pruefer", "nachpruefer", "abnahme")
    private val SOURCE_ID = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,63}")
    private val FILE = Regex("[A-Za-z0-9_.-]+\\.txt")
    private val MODES = setOf("neu", "spec", "korrektur")

    /** Schreibt die Eingabedatei des Agenten (falls er eine hat) und liefert den Auftragstext. */
    fun run(
        root: Path,
        runId: String,
        agent: String,
    ): String {
        require(agent in AGENTS) { "Unbekannter Agent: $agent (erlaubt: ${AGENTS.joinToString()})" }
        val worktree = root.toAbsolutePath().normalize()
        val dir = RunFiles.runDir(worktree, runId)
        require(dir.isDirectory()) { "Lauf fehlt: $dir" }
        val head = listOf("Lauf-ID: $runId", "Worktree: $worktree (alle Pfade absolut unter diesem Pfad)")
        val more =
            when (agent) {
                "extractor" -> extractor(dir)
                "gegenpruefer" -> listOf("Eingabe: ${verifyInput(dir)}")
                "bearbeiter" -> listOf("Modus: ${mode(dir)}")
                else -> emptyList()
            }
        return (head + more).joinToString("\n")
    }

    private fun verifyInput(dir: Path): Path {
        val tree = RunFiles.yaml.readTree(required(dir, "candidates.yaml").toFile())
        val list = if (tree.isArray) tree else requireNotNull(tree["candidates"]) { "candidates.yaml: Liste fehlt" }
        val located =
            RunFiles.yaml
                .readValue<Map<String, List<LocateResult>>>(required(dir, "located.yaml").toFile())["results"]
                .orEmpty()
                .associateBy { it.candidate }
        val entries =
            RunFiles.yaml.convertValue<List<Candidate>>(list).map { c ->
                val l = requireNotNull(located[c.id]) { "located.yaml: ${c.id} fehlt (locate erneut ausführen)" }
                VerifyInput(c.id, c.source, c.section, c.quote, c.statement, l.status, l.reason, l.locator)
            }
        return dir.resolve("verify-input.yaml").also { RunFiles.writeYaml(it, entries) }
    }

    private fun extractor(dir: Path): List<String> {
        val triage = RunFiles.yaml.readTree(required(dir, "triage.yaml").toFile())
        val keywords = triage["keywords"]?.map { it.asText().lowercase() }.orEmpty().filter { it.isNotBlank() }
        val text = dir.resolve("text")
        require(text.isDirectory()) { "text/ fehlt in $dir (sections zuerst ausführen)" }
        val sources = text.listDirectoryEntries().filter { it.isDirectory() && SOURCE_ID.matches(it.name) }.sortedBy { it.name }
        val sections = sources.flatMap { matching(it, keywords) }
        val file = dir.resolve("extract-input.yaml")
        RunFiles.writeYaml(file, mapOf("sections" to sections))
        return listOf("Quellen: ${sources.joinToString { "$it" }}", "Eingabe: $file", "Abschnitte nach Stichworten:") +
            sections.map { "- ${text.resolve(it.source).resolve(it.file)}" }.ifEmpty { listOf("- keine (aus toc.yaml wählen)") }
    }

    /** Abschnitte einer Quelle in Dokumentreihenfolge, die zu einem Stichwort passen. */
    private fun matching(
        source: Path,
        keywords: List<String>,
    ): List<SectionInput> {
        val requirements =
            RunFiles.yaml
                .readTree(required(source, "requirements.yaml").toFile())["requirements"]
                ?.groupBy({ it["section"].asText() }, { it["title"].asText() })
                .orEmpty()
        return RunFiles.yaml
            .readValue<Toc>(required(source, "toc.yaml").toFile())
            .sections
            .filter { entry ->
                val titles = (listOf(entry.title) + requirements[entry.number].orEmpty()).map { it.lowercase() }
                FILE.matches(entry.file) && keywords.any { k -> titles.any { k in it } }
            }.map { SectionInput(source.name, it.number, it.file, it.title, requirements[it.number]?.size ?: 0) }
    }

    private fun mode(dir: Path): String {
        val mode = RunFiles.yaml.readTree(required(dir, "triage.yaml").toFile())["mode"]?.asText()
        require(mode in MODES) { "triage.yaml: mode muss neu, spec oder korrektur sein (ist: $mode)" }
        return mode!!
    }

    private fun required(
        dir: Path,
        name: String,
    ) = dir.resolve(name).also { require(it.exists()) { "$name fehlt in $dir" } }
}
