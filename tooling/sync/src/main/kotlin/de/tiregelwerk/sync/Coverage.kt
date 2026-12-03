package de.tiregelwerk.sync

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.module.kotlin.readValue
import de.tiregelwerk.sync.RunFiles.list
import de.tiregelwerk.sync.RunFiles.listAt
import de.tiregelwerk.sync.RunFiles.str
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/** Eine Anforderung eines Dokuments (Eintrag in `requirements.yaml`): ID, Abschnittsnummer wie in `toc.yaml`, Titel der Kopfzeile. */
data class Requirement(
    val id: String,
    val section: String,
    val title: String,
)

/** Findet die Anforderungs-Kopfzeilen `<ID> - <Titel>` in Abschnittstexten (HTML und PDF gleich); Verweise im Fließtext zählen nicht. */
object Requirements {
    fun of(section: Section): List<Requirement> =
        Locate.REQ_HEADING
            .findAll(section.text)
            .map { Requirement(it.groupValues[1], section.number, it.groupValues[2].trim()) }
            .toList()
}

@JsonIgnoreProperties(ignoreUnknown = true)
private data class ReadSection(
    val source: String,
    val section: String,
)

@JsonIgnoreProperties(ignoreUnknown = true)
private data class RejectedInput(
    val id: String,
    val reason: String? = null,
)

/** `coverage.yaml` des `extractor`: gelesene Abschnitte und verworfene Anforderungen mit Grund. */
@JsonIgnoreProperties(ignoreUnknown = true)
private data class CoverageInput(
    val read: List<ReadSection> = emptyList(),
    val rejected: List<RejectedInput> = emptyList(),
)

data class RejectedRequirement(
    val id: String,
    val reason: String,
)

data class UnreadSection(
    val section: String,
    val requirements: Int,
)

/** Abdeckung einer Quelle in den gelesenen Abschnitten; [open] sind Anforderungen ohne Kandidat und ohne Verwurf. */
data class SourceCoverage(
    val source: String,
    val readSections: Int,
    val requirements: Int,
    val accepted: Int,
    val rejected: List<RejectedRequirement>,
    val open: List<String>,
    val unread: List<UnreadSection>,
) {
    fun line() =
        "$source: $requirements Anforderungen, $accepted aufgenommen, ${rejected.size} verworfen, ${open.size} offen, " +
            "${unread.size} Abschnitte nicht gelesen"
}

data class CoverageResult(
    val sources: List<SourceCoverage>,
    val violations: List<String>,
)

/**
 * `coverage`: vergleicht alle Anforderungen der gelesenen Abschnitte (`requirements.yaml`)
 * mit den Kandidaten (Fundstelle in `located.yaml`) und `coverage.yaml`; schreibt `coverage-result.yaml`.
 * Eine Anforderung ist aufgenommen, verworfen (mit Grund) oder offen. Verstöße stehen in [CoverageResult.violations].
 */
object Coverage {
    private const val MAX_LISTED = 10

    /** Anforderungen und Abschnittsnummern je Quelle aus `text/<quelle>/requirements.yaml` und `toc.yaml`. */
    private class Texts(
        val sourceIds: List<String>,
        val requirements: Map<String, List<Requirement>>,
        val sections: Map<String, Set<String>>,
    )

    fun run(
        root: Path,
        runId: String,
    ): CoverageResult {
        val dir = RunFiles.runDir(root, runId)
        val file = dir.resolve("coverage.yaml")
        RunCheck.requireValid(root, runId, CheckStep.EXTRACT)
        val input = RunFiles.yaml.readValue<CoverageInput>(file.toFile())
        val accepted = acceptedRequirements(root, runId)
        val violations = mutableListOf<String>()
        val texts = loadTexts(dir.resolve("text"), violations)
        val read = readSections(input.read, texts, violations)
        val reasons = rejectedReasons(input.rejected, violations)
        val result =
            texts.requirements.map { (source, all) -> sourceCoverage(source, all, read[source].orEmpty(), accepted, reasons, violations) }
        val known =
            texts.requirements
                .flatMap { (source, all) ->
                    all.filter { it.section in read[source].orEmpty() }.map { it.id }
                }.toSet()
        reasons.keys.filter { it !in known }.forEach { violations += "rejected: $it ist keine Anforderung eines gelesenen Abschnitts" }

        val out = CoverageResult(result, violations)
        RunFiles.writeYaml(dir.resolve("coverage-result.yaml"), out)
        return out
    }

    private fun loadTexts(
        text: Path,
        violations: MutableList<String>,
    ): Texts {
        val sourceIds =
            if (text.isDirectory()) {
                text
                    .listDirectoryEntries()
                    .filter { it.isDirectory() && RunFiles.SOURCE_ID.matches(it.name) }
                    .map { it.name }
                    .sorted()
            } else {
                emptyList()
            }
        val requirements = mutableMapOf<String, List<Requirement>>()
        val sections = mutableMapOf<String, Set<String>>()
        for (id in sourceIds) {
            val req = text.resolve("$id/requirements.yaml")
            if (!req.exists()) {
                violations += "Quelle $id: requirements.yaml fehlt (sections neu ausführen)"
                continue
            }
            requirements[id] =
                RunFiles.yaml
                    .readTree(req.toFile())
                    .list("requirements")
                    .map { Requirement(it.str("id").orEmpty(), it.str("section").orEmpty(), it.str("title").orEmpty()) }
            sections[id] =
                RunFiles.yaml
                    .readTree(text.resolve("$id/toc.yaml").toFile())
                    .list("sections")
                    .map { it.str("number").orEmpty() }
                    .toSet()
        }
        return Texts(sourceIds, requirements, sections)
    }

    /** Gelesene Abschnitte je Quelle; feste Reihenfolge, damit Verstöße nicht von der Reihenfolge der LLM-Ausgabe abhängen (Issue #41). */
    private fun readSections(
        input: List<ReadSection>,
        texts: Texts,
        violations: MutableList<String>,
    ): Map<String, Set<String>> {
        val read = mutableMapOf<String, MutableSet<String>>()
        for (r in input.distinct().sortedWith(compareBy({ it.source }, { it.section }))) {
            when {
                r.source !in texts.sourceIds -> violations += "read: unbekannte Quelle ${r.source}"
                r.source !in texts.requirements -> {}
                r.section !in texts.sections.getValue(r.source) ->
                    violations += "read: Abschnitt ${r.section} nicht im Inhaltsverzeichnis von ${r.source}"
                else -> read.getOrPut(r.source) { mutableSetOf() } += r.section
            }
        }
        return read
    }

    /** Grund je verworfener ID; bei doppeltem Verwurf zählt ein vorhandener Grund vor einem leeren, sonst der kleinste. */
    private fun rejectedReasons(
        input: List<RejectedInput>,
        violations: MutableList<String>,
    ): Map<String, String> {
        val reasons = LinkedHashMap<String, String>()
        for (r in input.sortedWith(compareBy({ it.id }, { it.reason.isNullOrBlank() }, { it.reason.orEmpty() }))) {
            if (r.reason.isNullOrBlank()) violations += "rejected: ${r.id} ohne Grund"
            reasons.putIfAbsent(
                r.id,
                r.reason
                    .orEmpty()
                    .replace(Regex("\\s+"), " ")
                    .trim(),
            )
        }
        return reasons
    }

    private fun sourceCoverage(
        source: String,
        all: List<Requirement>,
        readSet: Set<String>,
        accepted: Set<Pair<String, String>>,
        reasons: Map<String, String>,
        violations: MutableList<String>,
    ): SourceCoverage {
        val ids = all.filter { it.section in readSet }.map { it.id }.distinct()
        val done = ids.filter { (source to it) in accepted }
        val rejected = ids.filter { it !in done && it in reasons }.map { RejectedRequirement(it, reasons.getValue(it)) }
        val open = ids - done.toSet() - rejected.map { it.id }.toSet()
        val unread =
            all
                .filter { it.section !in readSet }
                .groupingBy { it.section }
                .eachCount()
                .map { UnreadSection(it.key, it.value) }
        if (open.isNotEmpty()) {
            val listed = open.take(MAX_LISTED).joinToString(", ") + if (open.size > MAX_LISTED) ", …" else ""
            violations += "Quelle $source: ${open.size} Anforderungen offen ($listed)"
        }
        return SourceCoverage(source, readSet.size, ids.size, done.size, rejected, open, unread)
    }

    /** Paare (Quelle, Anforderungs-ID) aus den Fundstellen der Kandidaten; `locate` läuft hier frisch, damit `located.yaml` nie veraltet ist. */
    private fun acceptedRequirements(
        root: Path,
        runId: String,
    ): Set<Pair<String, String>> {
        val located = Locate.run(root, runId)
        val tree = RunFiles.yaml.readTree(RunFiles.runDir(root, runId).resolve("candidates.yaml").toFile())
        val sourceOf = tree.listAt("candidates").orEmpty().associate { it.str("id").orEmpty() to it.str("source").orEmpty() }
        return located
            .filter { it.status == "gefunden" }
            .mapNotNull { r -> r.locator?.requirement?.let { sourceOf[r.candidate]?.to(it) } }
            .toSet()
    }
}

/** Abschnitt „Abdeckung“ des Prüfberichts aus `coverage-result.yaml`. */
internal object CoverageReport {
    class Part(
        val markdown: String,
        val checks: List<String>,
    )

    /** `null`, wenn `coverage-result.yaml` fehlt. */
    fun part(dir: Path): Part? {
        val file = dir.resolve("coverage-result.yaml")
        if (!Files.exists(file)) return null
        val sources = RunFiles.yaml.readTree(file.toFile()).list("sources")
        val md = StringBuilder("### Abdeckung\n\n")
        val checks = mutableListOf<String>()
        if (sources.isEmpty()) md.append("Keine Quelle mit Anforderungen.\n\n")
        for (s in sources) {
            val name = s.str("source").orEmpty()
            val open = s.list("open").map { it.asText() }
            val unread = s.list("unread")
            md.append(
                "- **$name**: ${s.str(
                    "requirements",
                ).orEmpty()} Anforderungen in gelesenen Abschnitten (${s.str("readSections").orEmpty()} Abschnitte), " +
                    "${s.str("accepted").orEmpty()} aufgenommen, ${s.list("rejected").size} verworfen, ${open.size} offen\n",
            )
            s
                .list(
                    "rejected",
                ).forEach { md.append("  - verworfen: ${it.str("id").orEmpty()}: ${it.str("reason").orEmpty().replace("|", "\\|")}\n") }
            if (open.isNotEmpty()) md.append("  - offen: ${open.joinToString(", ")}\n")
            if (unread.isNotEmpty()) {
                md.append(
                    "  - nicht gelesen: ${unread.joinToString(
                        ", ",
                    ) { "${it.str("section").orEmpty()} (${it.str("requirements").orEmpty()})" }}\n",
                )
            }
            if (open.isNotEmpty()) {
                checks +=
                    "Abdeckung $name: ${open.size} Anforderungen weder aufgenommen noch verworfen (${open.joinToString(", ")})"
            }
            if (unread.isNotEmpty()) {
                val total = unread.sumOf { it.str("requirements").orEmpty().toInt() }
                checks +=
                    "Abdeckung $name: ${unread.size} Abschnitte mit $total Anforderungen nicht gelesen (${unread.joinToString(
                        ", ",
                    ) { it.str("section").orEmpty() }})"
            }
        }
        return Part(md.append("\n").toString(), checks)
    }
}
