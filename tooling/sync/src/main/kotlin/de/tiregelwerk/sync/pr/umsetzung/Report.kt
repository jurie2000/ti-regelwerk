package de.tiregelwerk.sync.pr.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.umsetzung.Markdown.cell
import de.tiregelwerk.sync.gemeinsam.umsetzung.Markdown.norm
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import de.tiregelwerk.sync.gemeinsam.umsetzung.Verdicts
import de.tiregelwerk.sync.pr.umsetzung.ReportInput.Entry
import de.tiregelwerk.sync.pr.umsetzung.ReportInput.Inputs
import de.tiregelwerk.sync.pr.umsetzung.ReportInput.Link
import de.tiregelwerk.sync.pr.umsetzung.ReportInput.load
import java.nio.file.Files
import java.nio.file.Path

/**
 * Prüfbericht für die menschliche Abnahme, erzeugt aus `verified.yaml`, `candidates.yaml`,
 * `located.yaml`, `sources.yaml` und dem Diff von `data/` gegen `HEAD`. Erzeugt vom Werkzeug, zitiert Texte der Agents. Fakten werden den Kandidaten über `fact-ids.yaml`
 * zugeordnet, ohne diese Datei über die Aussage (bei `teilweise` über `suggestedStatement`); Neues ohne Beleg steht unter „Was prüfen?“.
 */
object Report {
    private val REJECTED = setOf("nicht_belegt", "nicht_auffindbar")

    /**
     * `null`, wenn `verified.yaml` fehlt (dann gibt es nichts zu berichten). [compact] lässt unter „Fakten ohne geänderten
     * Eintrag“ die belegten Zeilen weg (für einen zu langen PR-Text) und nennt ihre Zahl.
     */
    fun build(
        root: Path,
        runId: String,
        runner: Runner = SystemRunner,
        compact: Boolean = false,
    ): String? {
        val dir = RunFiles.runDir(root, runId)
        if (!Files.exists(dir.resolve("verified.yaml"))) return null
        val d = load(root, runId, dir, runner)
        return header(d) + whatToCheck(d) + entriesSection(d) + looseFactsSection(d, compact) + answeredSection(d) + rejectedSection(d) +
            d.coverage?.markdown.orEmpty() + d.packages?.markdown.orEmpty() + followUpSection(d.links) + openPointsSection(d)
    }

    private fun header(d: Inputs): String {
        val quellen =
            d.sources
                .joinToString("; ") { "${it.str("id")} ${it.str("newVersion") ?: "?"} (abgerufen ${it.str("retrieved") ?: "?"})" }
                .ifEmpty { "–" }
        val verdicts = d.links.groupingBy { it.verdict }.eachCount()
        val answeredCount = d.questions.count { isAnswered(it.second) }
        return "## Prüfbericht\n\n" +
            "- **Modus:** ${d.auftrag.str("mode")} · **Bereich:** ${d.auftrag.str("area").orEmpty()} · **Lauf:** ${d.runId}\n" +
            "- **Quellen:** $quellen\n" +
            "- **Zahlen:** Kandidaten ${d.candidates.size} · belegt ${verdicts["belegt"] ?: 0} · " +
            "teilweise ${verdicts["teilweise"] ?: 0} · " +
            "verworfen ${d.links.count { it.verdict in REJECTED }} · Gegenfragen ${d.questions.size} " +
            "(beantwortet $answeredCount, Entscheidung ${d.questions.size - answeredCount})\n\n"
    }

    /** Was prüfen? Reihenfolge nach Gewicht: ohne Beleg, widersprüchlich, teilweise, offene Entscheidungen, Lücken, Vertrauen. */
    private fun whatToCheck(d: Inputs): String {
        val check =
            factChecks(d) + linkChecks(d) + entryChecks(d) + d.coverage?.checks.orEmpty() + d.packages?.checks.orEmpty() +
                proposalChecks(d.dir) +
                effectChecks(d.links) + confidenceChecks(d)
        val body = if (check.isEmpty()) "Nichts Auffälliges.\n\n" else check.joinToString("\n") { "- $it" } + "\n\n"
        return "### Was prüfen?\n\n$body"
    }

    private fun factChecks(d: Inputs): List<String> {
        val withoutProof =
            d.facts.filter { d.byFact[it.str("id")] == null }.map {
                "**${it.str("id")}** hat keinen Beleg in `verified.yaml` (Aussage passt zu keinem belegten Kandidaten): " +
                    "„${norm(it.str("statement"))}“"
            }
        val differing =
            d.facts.mapNotNull { f ->
                val l = d.byFact[f.str("id")] ?: return@mapNotNull null
                if (d.statementOf(l) == norm(f.str("statement"))) return@mapNotNull null
                "**${f.str("id")}** Aussage weicht vom Kandidaten ${l.candidate.str("id")} ab: " +
                    "„${norm(f.str("statement"))}“ statt „${d.statementOf(l)}“"
            }
        return withoutProof + differing
    }

    private fun linkChecks(d: Inputs): List<String> =
        d.links.filter { it.verdict == "widersprüchlich" }.map {
            "**${it.candidate.str("id")}** ist widersprüchlich: ${norm(it.verified.str("reason"))}"
        } +
            d.links.filter { it.verdict == "teilweise" }.map {
                "**${it.candidate.str("id")}** nur teilweise belegt, übernommen als: „${d.statementOf(it)}“"
            } +
            d.questions.filter { !isAnswered(it.second) }.map { (l, q) ->
                val missing = if (q.str("class") == SOURCE_MISSING) "; Quelle fehlt: ${norm(q.str("answer"))}" else ""
                "Entscheidung zu **${l.candidate.str("id")}**: ${norm(q.str("q"))} (${blocking(q)}$missing)"
            } +
            d.accepted.filter { d.locator(it)?.str("link") == null }.map { "**${it.candidate.str("id")}** hat keinen Link zur Fundstelle" }

    private fun entryChecks(d: Inputs): List<String> =
        d.entries.filter { it.node.str("status") == "bestätigt" }.mapNotNull { e ->
            val proofs = e.factIds.mapNotNull { d.byFact[it] }
            if (proofs.isEmpty() || proofs.none { d.locator(it)?.str("requirement") != null }) {
                "`${e.id}` ist `bestätigt`, aber kein Beleg nennt eine Anforderungs-ID"
            } else {
                null
            }
        }

    private fun confidenceChecks(d: Inputs): List<String> {
        val medium = d.accepted.filter { confidenceOf(it.candidate, d.located) == "mittel" }.map { it.candidate.str("id") }
        val multi = d.accepted.filter { d.located[it.candidate.str("id")].list("warnings").any { w -> w.asText() == MULTI_WARNING } }
        val position =
            d.accepted
                .flatMap { a ->
                    d.located[a.candidate.str("id")].list("warnings").map { it.asText() }.filter { it != MULTI_WARNING }.map {
                        it to
                            a
                    }
                }.groupBy({ it.first }, {
                    it.second.candidate
                        .str("id")
                        .orEmpty()
                })
                .map { (warning, ids) -> "Warnung „$warning“ bei ${ids.joinToString(", ")}" }
        return listOfNotNull(
            medium.takeIf { it.isNotEmpty() }?.let { "Vertrauen „mittel“ (${it.size}): ${it.joinToString(", ")}" },
            multi.takeIf { it.isNotEmpty() }?.let { m ->
                "Mögliche Mehrfachaussage bei ${m.joinToString(", ") { it.candidate.str("id").orEmpty() }}"
            },
        ) + position
    }

    /** Je geändertem Eintrag ein Block mit seinen Fakten, Gegenprüfungen und Fragen. */
    private fun entriesSection(d: Inputs): String {
        if (d.entries.isEmpty()) return "### Einträge\n\nKeine geänderten Modell-Einträge.\n\n"
        return "### Einträge\n\n" + d.entries.joinToString("") { entryBlock(d, it) }
    }

    private fun entryBlock(
        d: Inputs,
        e: Entry,
    ): String {
        val label = if (e.added) "neu" else e.node.get("lastChange").str("type") ?: "geändert"
        val rows =
            e.factIds.map { fid ->
                val l = d.byFact[fid]
                val statement = cell(d.allFacts[fid].str("statement") ?: "(Fakt nicht gefunden)")
                if (l != null) {
                    "| $fid | $statement | ${d.place(l)} | „${cell(l.candidate.str("quote"))}“ | ${l.verdict} |"
                } else {
                    "| $fid | $statement | – | – | Bestand, nicht in diesem Lauf geprüft |"
                }
            }
        val notes = e.factIds.mapNotNull { d.byFact[it] }.flatMap { entryNotes(it) }
        val block =
            listOf("**`${e.id}` · ${e.node.str("name") ?: e.id}** ($label)", norm(e.node.str("summary")), "") +
                listOf("| Fakt | Aussage | Fundstelle | Prüfzitat | Urteil |", "|---|---|---|---|---|") + rows + listOf("") +
                notes.distinct() + listOf("- [ ] geprüft")
        return block.joinToString("\n") { "> $it".trimEnd() } + "\n\n"
    }

    private fun entryNotes(l: Link): List<String> =
        l.verified.list("counterChecks").map {
            "Gegenprüfung: ${it.str("where")} ${it.str("effect")} (${norm(it.str("finding"))})"
        } +
            l.verified.list("questions").map {
                if (isAnswered(it)) {
                    "Beantwortet: ${norm(it.str("q"))} → ${norm(it.str("answer"))}"
                } else {
                    "Entscheidung: ${norm(it.str("q"))} (${blocking(it)})"
                }
            }

    private fun looseFactsSection(
        d: Inputs,
        compact: Boolean,
    ): String {
        val used = d.entries.flatMap { it.factIds }.toSet()
        val loose = d.facts.filter { it.str("id") !in used }
        if (loose.isEmpty()) return ""
        val shown = if (compact) loose.filter { d.byFact[it.str("id")]?.verdict != "belegt" } else loose
        val omitted = loose.size - shown.size
        val hint =
            if (omitted == 0) {
                ""
            } else {
                "Gekürzt: $omitted belegte Fakten fehlen in dieser Tabelle (PR-Text zu lang). Sie stehen im Diff unter " +
                    "`data/facts/`, der volle Bericht liegt lokal in `runs/${d.runId}/pruefbericht.md`.\n\n"
            }
        val rows =
            shown.joinToString("") {
                val l = d.byFact[it.str("id")]
                val quote = l?.let { x -> "„${cell(x.candidate.str("quote"))}“" } ?: "–"
                "| ${it.str("id")} | ${cell(it.str("statement"))} | ${l?.let(d::place) ?: "–"} | $quote | ${l?.verdict ?: "ohne Beleg"} |\n"
            }
        val table = "| Fakt | Aussage | Fundstelle | Prüfzitat | Urteil |\n|---|---|---|---|---|\n$rows\n"
        return "### Fakten ohne geänderten Eintrag\n\n$hint$table"
    }

    private fun answeredSection(d: Inputs): String {
        val answered = d.questions.filter { isAnswered(it.second) }
        if (answered.isEmpty()) return ""
        return "### Vom Agent beantwortet\n\n" +
            answered.joinToString("") { (l, q) -> "- **${l.candidate.str("id")}**: ${norm(q.str("q"))} → ${norm(q.str("answer"))}\n" } +
            "\n"
    }

    private fun rejectedSection(d: Inputs): String {
        val rejected = d.links.filter { it.verdict in REJECTED || it.verdict == "ohne Urteil" }
        if (rejected.isEmpty()) return "### Verworfen\n\nNichts verworfen.\n\n"
        val rows =
            rejected.joinToString("") {
                val reason = it.verified.str("reason") ?: d.located[it.candidate.str("id")].str("reason") ?: "kein Urteil in verified.yaml"
                "| ${it.candidate.str("id")} | ${cell(it.candidate.str("statement"))} | ${it.verdict} | ${cell(reason)} |\n"
            }
        return "### Verworfen\n\n| Kandidat | Aussage | Urteil | Grund |\n|---|---|---|---|\n$rows\n"
    }

    private fun openPointsSection(d: Inputs): String {
        val open = d.sources.filter { it.str("status") == "unklar" }.map { "Quelle ${it.str("id")} übersprungen: ${norm(it.str("note"))}" }
        return "### Offene Punkte\n\n" +
            (open + "Fachliche Fragen und neue Dokumente stehen im Text oben (`proposal.md`).").joinToString("\n") { "- $it" } + "\n"
    }

    /** Klassen von Gegenfragen und das Feld für Folgeläufe in `verified.yaml`, die der Bericht auswertet (Skill `verify`). */
    const val ANSWERED = "beantwortet"
    const val SOURCE_MISSING = "quelle_fehlt"
    const val FOLLOW_UP = "followUp"

    /** Feste Überschriften von `proposal.md` (Skill `propose`), in dieser Reihenfolge. */
    val PROPOSAL_HEADINGS =
        listOf(
            "## Quellen",
            "## Fakten",
            "## Modell-Einträge",
            "## Geprüft, unverändert:",
            "## Geklärt",
            "## Folgelauf",
            "## Offene Punkte",
        )

    /** Fehlende feste Überschriften in `proposal.md`; ohne die Datei nichts. */
    private fun proposalChecks(dir: Path): List<String> {
        val file = dir.resolve("proposal.md")
        if (!Files.exists(file)) return emptyList()
        val lines = Files.readAllLines(file).map { it.trimEnd() }.toSet()
        val missing = PROPOSAL_HEADINGS.filter { it !in lines }
        return if (missing.isEmpty()) emptyList() else listOf("`proposal.md` fehlt: ${missing.joinToString(", ") { "`$it`" }}")
    }

    /** Sammelzeile für Gegenstellen mit `effect` außerhalb des festen Vokabulars. */
    private fun effectChecks(links: List<Link>): List<String> {
        val bad = links.filter { l -> l.verified.list("counterChecks").any { it.str("effect") !in Verdicts.EFFECTS } }
        if (bad.isEmpty()) return emptyList()
        val values =
            bad.flatMap { l -> l.verified.list("counterChecks").map { it.str("effect") } }.filter { it !in Verdicts.EFFECTS }.distinct()
        val ids = bad.joinToString(", ") { it.candidate.str("id").orEmpty() }
        return listOf(
            "Gegenstellen mit `effect` außerhalb des festen Vokabulars (${bad.size}: $ids): " +
                values.joinToString(", ") { "„${it ?: "leer"}“" },
        )
    }

    /** `followUp` aus `verified.yaml`: Kandidat, Quelle, Abschnitt, Aussage; ohne Eintrag kein Abschnitt. */
    private fun followUpSection(links: List<Link>): String {
        val rows = links.flatMap { l -> l.verified.list(FOLLOW_UP).map { l to it } }
        if (rows.isEmpty()) return ""
        return "### Folgelauf\n\n" +
            rows.joinToString("\n", postfix = "\n\n") { (l, f) ->
                "- **${l.candidate.str(
                    "id",
                )}**: ${f.str("source") ?: "?"}, Abschnitt ${f.str("section") ?: "?"}: ${norm(f.str("statement"))}"
            }
    }

    /** Eine Frage gilt als beantwortet, wenn der Agent sie eingeordnet (`class: beantwortet`) und eine Antwort mit Fundstelle gegeben hat. */
    private const val MULTI_WARNING = "mehrere Aussagen?"

    /** Vertrauen aus `located.yaml`; Rückfall auf das Feld im Kandidaten (ältere Läufe). */
    private fun confidenceOf(
        candidate: JsonNode,
        located: Map<String?, JsonNode>,
    ) = located[candidate.str("id")].str("confidence") ?: candidate.str("confidence")

    private fun isAnswered(q: JsonNode) = q.str("class") == ANSWERED && !q.str("answer").isNullOrBlank()

    private fun blocking(q: JsonNode) = if (q.str("blocking") in setOf("ja", "true")) "blockierend" else "nicht blockierend"
}
