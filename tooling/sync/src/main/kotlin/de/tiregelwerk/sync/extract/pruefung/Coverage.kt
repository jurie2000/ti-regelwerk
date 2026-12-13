package de.tiregelwerk.sync.extract.pruefung

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.readValue
import de.tiregelwerk.sync.gemeinsam.pruefung.requireCheck
import de.tiregelwerk.sync.gemeinsam.umsetzung.Markdown
import de.tiregelwerk.sync.gemeinsam.umsetzung.NaturalOrder
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.listAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import de.tiregelwerk.sync.sections.umsetzung.Anforderungsfilter
import de.tiregelwerk.sync.sections.umsetzung.Requirement
import de.tiregelwerk.sync.sections.umsetzung.Requirements
import de.tiregelwerk.sync.sections.umsetzung.Toc
import de.tiregelwerk.sync.verify.umsetzung.Locate
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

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

@JsonIgnoreProperties(ignoreUnknown = true)
private data class RejectedTextInput(
    val source: String,
    val section: String,
    val reason: String? = null,
)

/** `coverage.yaml` des `extractor`: gelesene Abschnitte, verworfene Anforderungen und verworfener Text ohne Anforderung, je mit Grund. */
@JsonIgnoreProperties(ignoreUnknown = true)
private data class CoverageInput(
    val read: List<ReadSection> = emptyList(),
    val rejected: List<RejectedInput> = emptyList(),
    val rejectedText: List<RejectedTextInput> = emptyList(),
)

data class RejectedRequirement(
    val id: String,
    val reason: String,
)

data class RejectedText(
    val section: String,
    val reason: String,
)

/**
 * Abdeckung von Text ohne Anforderung: [sections] gelesene Abschnitte mit mindestens [Requirements.MIN_FREE_WORDS]
 * Wörtern außerhalb der Anforderungsblöcke; [open] sind Abschnitte ohne Kandidat dort und ohne Verwurf.
 */
data class TextCoverage(
    val sections: Int,
    val accepted: Int,
    val rejected: List<RejectedText>,
    val open: List<String>,
)

data class UnreadSection(
    val section: String,
    val requirements: Int,
)

/**
 * Abdeckung einer Quelle in den gelesenen Abschnitten; [open] sind Anforderungen ohne Kandidat und ohne Verwurf.
 * [outOfScope] sind Anforderungen, die im Modus `korrektur` kein Stichwort des Auftrags enthalten (`Anforderungsfilter`);
 * sie sind weder offen noch verworfen und bleiben für einen Folgelauf.
 */
data class SourceCoverage(
    val source: String,
    val readSections: Int,
    val requirements: Int,
    val accepted: Int,
    val rejected: List<RejectedRequirement>,
    val open: List<String>,
    val unread: List<UnreadSection>,
    val text: TextCoverage,
    val outOfScope: List<String> = emptyList(),
) {
    fun line() =
        "$source: $requirements Anforderungen, ${counts("$accepted", rejected.size, open.size)}, ${unread.size} Abschnitte nicht gelesen" +
            (if (outOfScope.isEmpty()) "" else ", ${outOfScope.size} außerhalb des Auftrags") +
            if (text.sections ==
                0
            ) {
                ""
            } else {
                "; Text ohne Anforderung in ${text.sections} Abschnitten: ${counts("${text.accepted}", text.rejected.size, text.open.size)}"
            }
}

/** Gemeinsamer Satzteil für Kommandozeile und Prüfbericht. */
private fun counts(
    accepted: String,
    rejected: Int,
    open: Int,
) = "$accepted aufgenommen, $rejected verworfen, $open offen"

data class CoverageResult(
    val sources: List<SourceCoverage>,
    val violations: List<String>,
)

/**
 * `coverage`: gleicht Anforderungen und Text ohne Anforderung der gelesenen Abschnitte mit den Fundstellen der
 * Kandidaten und `coverage.yaml` ab; schreibt `coverage-result.yaml`. Nur ein Verwurf mit Grund zählt.
 */
object Coverage {
    private const val MAX_LISTED = 10

    /** Anforderungen je Quelle aus `text/<quelle>/requirements.yaml`, Abschnittsdateien je Nummer aus `toc.yaml`. */
    private class Texts(
        val dir: Path,
        val sourceIds: List<String>,
        val requirements: Map<String, List<Requirement>>,
        val sections: Map<String, Map<String, List<String>>>,
    )

    /** Fundstelle eines gefundenen Kandidaten; [requirement] wie in `located.yaml`. */
    private class CandidateLocation(
        val id: String,
        val note: String?,
        val source: String,
        val section: String,
        val requirement: String?,
    )

    /** Gemeinsame Eingaben je Quelle; [violations] sammelt alle Verstöße des Laufs. */
    private class Inputs(
        val texts: Texts,
        val read: Map<String, Set<String>>,
        val locations: List<CandidateLocation>,
        val reasons: Map<String, String>,
        val textReasons: Map<Pair<String, String>, String>,
        val violations: MutableList<String>,
        /** Stichworte des Anforderungsfilters (Modus `korrektur`), sonst `null`. */
        val focus: List<String>?,
    ) {
        val accepted = locations.mapNotNull { l -> l.requirement?.let { l.source to it } }.toSet()

        fun readOf(source: String) = read[source].orEmpty()
    }

    fun run(
        root: Path,
        runId: String,
    ): CoverageResult {
        val dir = RunFiles.runDir(root, runId)
        val file = dir.resolve("coverage.yaml")
        requireCheck(root, runId) { extract() }
        val input = RunFiles.yaml.readValue<CoverageInput>(file.toFile())
        val locations = candidateLocations(root, runId)
        val violations = mutableListOf<String>()
        val texts = loadTexts(dir.resolve("text"), violations)
        val read = readSections(input.read, texts, violations)
        val inputs =
            Inputs(
                texts,
                read,
                locations,
                rejectedReasons(input.rejected, violations),
                rejectedTextReasons(input.rejectedText, read, violations),
                violations,
                focus(dir),
            )
        val result = texts.requirements.map { (source, all) -> sourceCoverage(source, all, inputs) }
        unknownRejected(inputs)
        variantNotes(inputs)

        val out = CoverageResult(result, violations)
        RunFiles.writeYaml(dir.resolve("coverage-result.yaml"), out)
        return out
    }

    /** Stichworte des Anforderungsfilters aus `auftrag.yaml`; ohne Datei (frühe Läufe) gilt kein Filter. */
    private fun focus(dir: Path): List<String>? {
        val file = dir.resolve(RunFiles.AUFTRAG)
        return if (file.exists()) Anforderungsfilter.keywords(RunFiles.auftrag(file)) else null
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
        val sections = mutableMapOf<String, Map<String, List<String>>>()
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
                    .groupBy({ it.str("number").orEmpty() }, { it.str("file").orEmpty() })
        }
        return Texts(text, sourceIds, requirements, sections)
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
            reasons.putIfAbsent(r.id, clean(r.reason))
        }
        return reasons
    }

    /** Grund je verworfenem Text (Quelle, Abschnitt); Regeln wie [rejectedReasons], nur für gelesene Abschnitte. */
    private fun rejectedTextReasons(
        input: List<RejectedTextInput>,
        read: Map<String, Set<String>>,
        violations: MutableList<String>,
    ): Map<Pair<String, String>, String> {
        val reasons = LinkedHashMap<Pair<String, String>, String>()
        val order = compareBy<RejectedTextInput>({ it.source }, { it.section }, { it.reason.isNullOrBlank() }, { it.reason.orEmpty() })
        for (r in input.sortedWith(order)) {
            val name = "rejectedText: Abschnitt ${r.section} von ${r.source}"
            when {
                r.section !in read[r.source].orEmpty() -> violations += "$name ist kein gelesener Abschnitt"
                r.reason.isNullOrBlank() -> violations += "$name ohne Grund"
            }
            reasons.putIfAbsent(r.source to r.section, clean(r.reason))
        }
        return reasons
    }

    private fun clean(reason: String?) = reason.orEmpty().replace(Regex("\\s+"), " ").trim()

    private fun listed(items: List<String>) = items.take(MAX_LISTED).joinToString(", ") + if (items.size > MAX_LISTED) ", …" else ""

    /** Ein Kandidat deckt Text ab, wenn seine Fundstelle keine Anforderung dieses Abschnitts trägt (auch: Verweis auf fremde ID). */
    private fun textCoverage(
        source: String,
        inputs: Inputs,
    ): TextCoverage {
        val texts = inputs.texts
        val headingIds = texts.requirements.getValue(source).groupBy({ it.section }, { it.id })
        val files = texts.sections.getValue(source)
        val withText =
            inputs.readOf(source).sortedWith(NaturalOrder).filter { section ->
                files[section].orEmpty().sumOf { Requirements.freeWords(sectionText(texts.dir, source, it)) } >= Requirements.MIN_FREE_WORDS
            }
        val done =
            withText.filter { section ->
                inputs.locations.any { it.source == source && it.section == section && it.requirement !in headingIds[section].orEmpty() }
            }
        val reasons = inputs.textReasons
        val rejected = withText.filter { it !in done && (source to it) in reasons }.map { RejectedText(it, reasons.getValue(source to it)) }
        val open = withText - done.toSet() - rejected.map { it.section }.toSet()
        if (open.isNotEmpty()) {
            inputs.violations +=
                "Quelle $source: ${open.size} Abschnitte mit Text ohne Anforderung offen (${listed(open)})"
        }
        return TextCoverage(withText.size, done.size, rejected, open)
    }

    private fun sectionText(
        dir: Path,
        source: String,
        file: String,
    ): String {
        if (!Toc.FILE.matches(file)) throw IOException("Quelle $source: ungültiger Dateiname in toc.yaml: $file")
        return Files.readString(dir.resolve("$source/$file"))
    }

    private fun sourceCoverage(
        source: String,
        all: List<Requirement>,
        inputs: Inputs,
    ): SourceCoverage {
        val text = textCoverage(source, inputs)
        val readSet = inputs.readOf(source)
        val reasons = inputs.reasons
        val ids = all.filter { it.section in readSet }.map { it.id }.distinct()
        val done = ids.filter { (source to it) in inputs.accepted }
        val rejected = ids.filter { it !in done && it in reasons }.map { RejectedRequirement(it, reasons.getValue(it)) }
        val outside = outOfScope(source, ids - done.toSet() - rejected.map { it.id }.toSet(), inputs)
        val open = ids - done.toSet() - rejected.map { it.id }.toSet() - outside.toSet()
        val unread =
            all
                .filter { it.section !in readSet }
                .groupingBy { it.section }
                .eachCount()
                .map { UnreadSection(it.key, it.value) }
        if (open.isNotEmpty()) inputs.violations += "Quelle $source: ${open.size} Anforderungen offen (${listed(open)})"
        return SourceCoverage(source, readSet.size, ids.size, done.size, rejected, open, unread, text, outside)
    }

    /** Anforderungen aus [pending] (weder aufgenommen noch verworfen), die der Anforderungsfilter nicht zum Auftrag zählt. */
    private fun outOfScope(
        source: String,
        pending: List<String>,
        inputs: Inputs,
    ): List<String> {
        val focus = inputs.focus ?: return emptyList()
        val files = inputs.texts.sections.getValue(source)
        val splits =
            inputs
                .readOf(source)
                .flatMap { files[it].orEmpty() }
                .map { Anforderungsfilter.split(sectionText(inputs.texts.dir, source, it), focus) }
        val inScope = splits.flatMap { it.inScope }.toSet()
        // Nur eine ID mit Block ohne Stichwort gilt als außerhalb; eine, die der Text nicht als Block trägt, bleibt offen.
        val outside = splits.flatMap { it.outside }.toSet() - inScope
        return pending.filter { it in outside }
    }

    /** Zu einer Anforderung mit anderen Fassungen (`A_1`, `A_1-02`) muss die `note` des Kandidaten jede andere Fassung als ganze ID nennen. */
    private fun variantNotes(inputs: Inputs) {
        val ids = inputs.texts.requirements.mapValues { (_, all) -> all.map { it.id } }
        inputs.locations.forEach { l ->
            val req = l.requirement ?: return@forEach
            val missing =
                Requirements.variants(ids[l.source].orEmpty(), req).filterNot {
                    l.note != null &&
                        Requirements.mentions(l.note, it)
                }
            if (missing.isNotEmpty()) {
                inputs.violations += "Kandidat ${l.id}: $req hat weitere Fassungen, die note nennt ${missing.joinToString()} nicht"
            }
        }
    }

    private fun unknownRejected(inputs: Inputs) {
        val known =
            inputs.texts.requirements
                .flatMap { (source, all) -> all.filter { it.section in inputs.readOf(source) }.map { it.id } }
                .toSet()
        inputs.reasons.keys
            .filter { it !in known }
            .forEach { inputs.violations += "rejected: $it ist keine Anforderung eines gelesenen Abschnitts" }
    }

    /** Fundstellen der gefundenen Kandidaten; `locate` läuft hier frisch, damit `located.yaml` nie veraltet ist. */
    private fun candidateLocations(
        root: Path,
        runId: String,
    ): List<CandidateLocation> {
        val located = Locate.run(root, runId)
        val tree = RunFiles.yaml.readTree(RunFiles.runDir(root, runId).resolve("candidates.yaml").toFile())
        val byId = tree.listAt("candidates").orEmpty().associateBy { it.str("id").orEmpty() }
        return located
            .filter { it.status == "gefunden" }
            .mapNotNull { r ->
                r.locator?.let { l ->
                    byId[r.candidate]?.let {
                        CandidateLocation(
                            r.candidate,
                            it.str("note"),
                            it.str("source").orEmpty(),
                            l.section,
                            l.requirement,
                        )
                    }
                }
            }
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
            val outside = s.list("outOfScope").map { it.asText() }
            md.append(
                "- **$name**: ${s.str(
                    "requirements",
                ).orEmpty()} Anforderungen in gelesenen Abschnitten (${s.str("readSections").orEmpty()} Abschnitte), " +
                    "${counts(s.str("accepted").orEmpty(), s.list("rejected").size, open.size)}\n",
            )
            s
                .list(
                    "rejected",
                ).forEach { md.append("  - verworfen: ${it.str("id").orEmpty()}: ${Markdown.inline(it.str("reason"))}\n") }
            if (open.isNotEmpty()) md.append("  - offen: ${open.joinToString(", ")}\n")
            if (outside.isNotEmpty()) md.append("  - außerhalb des Auftrags (kein Stichwort im Text): ${outside.joinToString(", ")}\n")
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
            if (outside.isNotEmpty()) {
                checks +=
                    "Abdeckung $name: ${outside.size} Anforderungen außerhalb des Auftrags nicht aufgenommen, " +
                    "für einen Folgelauf (${outside.joinToString(", ")})"
            }
            textPart(name, s.get("text"), md, checks)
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

    /** Zeilen zu Text ohne Anforderung; nichts, wenn kein gelesener Abschnitt solchen Text hat. */
    private fun textPart(
        name: String,
        text: JsonNode?,
        md: StringBuilder,
        checks: MutableList<String>,
    ) {
        val sections = text.str("sections")?.toIntOrNull() ?: 0
        if (sections == 0) return
        val open = text.list("open").map { it.asText() }
        val rejected = text.list("rejected")
        md.append(
            "  - Text ohne Anforderung: $sections Abschnitte, ${counts(text.str("accepted").orEmpty(), rejected.size, open.size)}\n",
        )
        rejected.forEach {
            md.append("    - verworfen: ${it.str("section").orEmpty()}: ${Markdown.inline(it.str("reason"))}\n")
        }
        if (open.isNotEmpty()) {
            md.append("    - offen: ${open.joinToString(", ")}\n")
            checks +=
                "Abdeckung $name: ${open.size} Abschnitte mit Text ohne Anforderung weder aufgenommen noch verworfen (${open.joinToString(
                    ", ",
                )})"
        }
    }
}
