package de.tiregelwerk.sync.ablauf.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.readValue
import de.tiregelwerk.sync.abnahme.umsetzung.AbnahmeInput
import de.tiregelwerk.sync.extract.umsetzung.PackageState
import de.tiregelwerk.sync.extract.umsetzung.Packages
import de.tiregelwerk.sync.extract.umsetzung.SectionInput
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import de.tiregelwerk.sync.propose.umsetzung.DraftFacts
import de.tiregelwerk.sync.review.umsetzung.ReviewInput
import de.tiregelwerk.sync.sections.umsetzung.Anforderungsfilter
import de.tiregelwerk.sync.sections.umsetzung.Toc
import de.tiregelwerk.sync.verify.umsetzung.Locate
import de.tiregelwerk.sync.verify.umsetzung.LocateResult
import de.tiregelwerk.sync.verify.umsetzung.Locator
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText

/** Agents, für die `agent-input` einen Auftrag erzeugt. */
enum class Agent {
    EXTRACTOR,
    GEGENPRUEFER,
    LUECKENPRUEFER,
    BEARBEITER,
    PRUEFER,
    ABNAHME,
    ;

    val id = name.lowercase()

    companion object {
        fun of(id: String) =
            requireNotNull(entries.firstOrNull { it.id == id }) {
                "Unbekannter Agent: $id (erlaubt: ${entries.joinToString { it.id }})"
            }
    }
}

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

/**
 * `agent-input`: erzeugt den Auftrag an einen Agenten samt Eingabedatei, damit jeder Lauf dieselbe Eingabe bekommt.
 * Die Ausgabe enthält nur Pfade, Lauf-ID und Modus, nie Texte aus Quellen (diese stehen in den Dateien).
 */
object AgentInput {
    /**
     * Schreibt die Eingabedatei des Agenten (falls er eine hat) und liefert den Auftragstext. [runner] ruft nur für den
     * `pruefer` und die `abnahme` `git` auf (Basis [base], Standard `origin/main`).
     */
    fun run(
        root: Path,
        runId: String,
        agent: Agent,
        paket: Int? = null,
        runner: Runner = SystemRunner,
        base: String? = null,
    ): String {
        require(paket == null || agent == Agent.EXTRACTOR) { "--paket gilt nur für den extractor" }
        require(base == null || agent == Agent.PRUEFER || agent == Agent.ABNAHME) { "--base gilt nur für pruefer und abnahme" }
        val worktree = root.toAbsolutePath().normalize()
        val dir = RunFiles.runDir(worktree, runId)
        require(dir.isDirectory()) { "Lauf fehlt: $dir" }
        val head = listOf("Lauf-ID: $runId", "Worktree: $worktree (alle Pfade absolut unter diesem Pfad)")
        val agentLines =
            when (agent) {
                Agent.EXTRACTOR -> writeExtractInput(dir, paket ?: PackageState.open(dir).firstOrNull() ?: 1)
                Agent.GEGENPRUEFER -> listOf("Eingabe: ${writeVerifyInput(dir)}")
                Agent.LUECKENPRUEFER -> luecken(dir)
                Agent.BEARBEITER -> bearbeiter(dir)
                Agent.PRUEFER -> listOf("Eingabe: ${ReviewInput.write(worktree, runId, runner, base ?: ReviewInput.DEFAULT_BASE)}")
                Agent.ABNAHME -> AbnahmeInput.write(worktree, runId, runner, base ?: ReviewInput.DEFAULT_BASE)
            }
        return (head + agentLines).joinToString("\n")
    }

    /** Der `bearbeiter` bekommt den Modus und, wenn `draft-facts` gelaufen ist, dessen Report (die Fakten stehen dann schon in `data/`). */
    private fun bearbeiter(dir: Path): List<String> {
        val report = dir.resolve(DraftFacts.OUTPUT)
        return listOf("Modus: ${RunFiles.mode(RunFiles.auftrag(required(dir, RunFiles.AUFTRAG)))}") +
            if (report.exists()) listOf("Rohentwurf: $report") else emptyList()
    }

    /** Der `lueckenpruefer` liest drei feste Dateien selbst und schreibt `selection-review.yaml`; es gibt keine eigene Eingabedatei. */
    private fun luecken(dir: Path): List<String> =
        listOf(RunFiles.AUFTRAG, "catalog.yaml", "selection.yaml").map { "Eingabe: ${required(dir, it)}" } +
            "Ausgabe: ${dir.resolve("selection-review.yaml")}"

    private fun writeVerifyInput(dir: Path): Path {
        val candidates = Locate.readCandidates(required(dir, "candidates.yaml"))
        val locatedFile = required(dir, "located.yaml")
        val located =
            RunFiles
                .reading("located.yaml") { RunFiles.yaml.readValue<Map<String, List<LocateResult>>>(locatedFile.toFile()) }["results"]
                .orEmpty()
                .associateBy { it.candidate }
        val entries =
            candidates.map { candidate ->
                val location =
                    requireNotNull(located[candidate.id]) { "located.yaml: ${candidate.id} fehlt (locate erneut ausführen)" }
                VerifyInput(
                    candidate.id,
                    candidate.source,
                    candidate.section,
                    candidate.quote,
                    candidate.statement,
                    location.status,
                    location.reason,
                    location.locator,
                )
            }
        return dir.resolve("verify-input.yaml").also { RunFiles.writeYaml(it, entries) }
    }

    private fun writeExtractInput(
        dir: Path,
        paket: Int,
    ): List<String> {
        val auftrag = RunFiles.auftrag(required(dir, RunFiles.AUFTRAG))
        val keywords = keywords(auftrag)
        // Eine neue Quelle wird ganz gelesen: Stichworte würden Abschnitte mit Anforderungen auslassen.
        val whole = auftrag["mode"]?.asText() == "neu"
        val text = dir.resolve("text")
        require(text.isDirectory()) { "text/ fehlt in $dir (sections zuerst ausführen)" }
        val sources = text.listDirectoryEntries().filter { it.isDirectory() }.sortedBy { it.name }
        // Der Name selbst steht nicht in der Meldung: Sie geht an die Hauptsitzung.
        require(sources.all { RunFiles.SOURCE_ID.matches(it.name) }) { "$text: Quellordner mit unzulässigem Namen" }
        val focus = Anforderungsfilter.keywords(auftrag) != null
        val packages = Packages.of(sources.flatMap { matching(it, keywords, whole, focus) }, SectionInput::chars)
        require(paket in 1..packages.size) { "Paket $paket gibt es nicht (${packages.size} Pakete)" }
        require(paket !in PackageState.closed(dir)) { "Paket $paket ist schon abgeschlossen" }
        require(!dir.resolve("candidates.yaml").exists()) {
            "candidates.yaml eines unfertigen Pakets liegt im Lauf: erst verify und package-close, oder package-reset"
        }
        val sections = packages[paket - 1]
        Packages.requireSame(dir, packages)
        RunFiles.writeYaml(dir.resolve(Packages.FILE), Packages.plan(packages, keywords))
        val file = dir.resolve(Packages.INPUT)
        RunFiles.writeYaml(file, mapOf(Packages.KEY_PACKAGE to paket, Packages.KEY_PACKAGES to packages.size, "sections" to sections))
        val hint =
            when {
                whole -> listOf("Modus neu: alle Abschnitte der Quelle, die Stichworte wählen nicht aus.")
                keywords.isEmpty() -> listOf("Keine Stichworte in auftrag.yaml, daher keine Vorauswahl.")
                focus ->
                    listOf(
                        "Modus korrektur: Nimm je Abschnitt nur die Anforderungen aus `anforderungen` in $file auf. " +
                            "Die übrigen meldet `coverage` als außerhalb des Auftrags; sie bleiben für einen Folgelauf.",
                    )
                else -> emptyList()
            }
        return listOf(
            "Quellen: ${sources.joinToString()}",
            "Paket: $paket von ${packages.size}",
            "Erste Kandidaten-ID: ${PackageState.nextId(dir)}",
            "Eingabe: $file",
        ) +
            hint +
            joinLocations(text, sections)
    }

    private fun joinLocations(
        text: Path,
        sections: List<SectionInput>,
    ) = listOf("Abschnitte nach Stichworten:") +
        sections.map { "- ${text.resolve(it.source).resolve(it.file)}" }.ifEmpty { listOf("- keine (aus toc.yaml wählen)") }

    private fun keywords(auftrag: JsonNode): List<String> {
        val keywords = auftrag["keywords"]
        require(keywords != null && keywords.isArray) { "auftrag.yaml: keywords fehlt oder ist keine Liste" }
        return Anforderungsfilter.terms(auftrag)
    }

    /**
     * Abschnitte einer Quelle in Dokumentreihenfolge, deren Titel, Anforderungstitel oder Text ein Stichwort enthält; mit [whole]
     * alle ohne `skip`. Mit [focus] (Modus `korrektur`) nennt jeder Abschnitt die Anforderungen, die zum Auftrag gehören.
     */
    private fun matching(
        source: Path,
        keywords: List<String>,
        whole: Boolean,
        focus: Boolean,
    ): List<SectionInput> {
        val requirements = requirementTitles(source)
        val tocName = "text/${source.name}/toc.yaml"
        val tocFile = required(source, "toc.yaml")
        val toc = RunFiles.reading(tocName) { RunFiles.yaml.readValue<Toc>(tocFile.toFile()) }
        require(toc.sections.all { Toc.FILE.matches(it.file) }) { "$tocName: sections.file mit unzulässigem Namen" }
        return toc.sections
            .filter { it.skip == null }
            .mapNotNull { entry ->
                val titles = (listOf(entry.title) + requirements[entry.number].orEmpty()).map { it.lowercase() }
                val titleHit = keywords.any { k -> titles.any { k in it } }
                // Den Text lesen nur, wenn er entscheidet (kein Titeltreffer, nicht neu) oder der Filter ihn braucht.
                val text = if (focus || !(whole || titleHit)) body(source, entry.file) else ""
                val lower = text.lowercase()
                if (!(whole || titleHit || keywords.any { it in lower })) return@mapNotNull null
                SectionInput(
                    source.name,
                    entry.number,
                    entry.file,
                    entry.title,
                    requirements[entry.number]?.size ?: 0,
                    entry.chars,
                    if (focus) Anforderungsfilter.inScope(text, keywords) else null,
                )
            }
    }

    /** Text eines Abschnitts; fehlt die Datei, ist `sections` nicht gelaufen oder das Verzeichnis beschädigt. */
    private fun body(
        source: Path,
        file: String,
    ): String {
        val path = source.resolve(file)
        require(path.exists()) { "text/${source.name}/$file fehlt (sections erneut ausführen)" }
        return path.readText()
    }

    /** Anforderungstitel je Abschnittsnummer aus `requirements.yaml`. */
    private fun requirementTitles(source: Path): Map<String, List<String>> {
        val name = "text/${source.name}/requirements.yaml"
        val file = required(source, "requirements.yaml")
        val list = RunFiles.reading(name) { RunFiles.yaml.readTree(file.toFile()) }["requirements"]
        require(list != null && list.isArray) { "$name: requirements fehlt oder ist keine Liste" }
        return list.groupBy(
            { requireNotNull(it["section"]) { "$name: section fehlt" }.asText() },
            { requireNotNull(it["title"]) { "$name: title fehlt" }.asText() },
        )
    }

    private fun required(
        dir: Path,
        name: String,
    ) = dir.resolve(name).also { require(it.exists()) { "$name fehlt in $dir" } }
}
