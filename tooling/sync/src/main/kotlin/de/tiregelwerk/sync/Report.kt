package de.tiregelwerk.sync

import com.fasterxml.jackson.databind.JsonNode
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Prüfbericht für die menschliche Abnahme (docs/001-pflege.md, Abschnitt 6.5), erzeugt aus `verified.yaml`, `candidates.yaml`,
 * `located.yaml`, `sources.yaml` und dem Diff von `data/` gegen `HEAD`. Kein LLM-Text. Fakten werden den Kandidaten über `fact-ids.yaml`
 * zugeordnet, ohne diese Datei über die Aussage (bei `teilweise` über `suggestedStatement`); Neues ohne Beleg steht unter „Was prüfen?“.
 */
object Report {
    private val WS = Regex("\\s+")
    private val REJECTED = setOf("nicht_belegt", "nicht_auffindbar")

    private fun norm(s: String?) = s.orEmpty().replace(WS, " ").trim()

    private fun cell(s: String?) = norm(s).replace("|", "\\|")

    private val CHUNK = Regex("\\d+|\\D+")

    /** Natürliche Ordnung: Zahlenteile zählen als Zahl, also 4.2 vor 4.10 und K-2 vor K-10. */
    internal val NATURAL =
        Comparator<String> { a, b ->
            val x = CHUNK.findAll(a).map { it.value }.toList()
            val y = CHUNK.findAll(b).map { it.value }.toList()
            x
                .zip(y)
                .map { (p, q) ->
                    if (p[0].isDigit() && q[0].isDigit()) {
                        compareValuesBy(p, q, { it.trimStart('0').length }, { it.trimStart('0') })
                    } else {
                        p.compareTo(q)
                    }
                }.firstOrNull { it != 0 } ?: x.size.compareTo(y.size)
        }

    /** Das LLM liefert Kandidaten in wechselnder Reihenfolge; der Bericht ordnet sie fest nach ID. */
    private val CANDIDATE_ORDER = compareBy<JsonNode, String>(NATURAL) { it.str("id").orEmpty() }

    private fun JsonNode?.str(key: String): String? = this?.get(key)?.takeIf { !it.isNull }?.asText()

    private fun JsonNode?.list(key: String): List<JsonNode> =
        this
            ?.get(key)
            ?.takeIf { it.isArray }
            ?.toList()
            .orEmpty()

    private fun listFile(
        file: Path,
        key: String,
    ): List<JsonNode> {
        if (!Files.exists(file)) return emptyList()
        val tree = RunFiles.yaml.readTree(file.toFile())
        return if (tree.isArray) tree.toList() else tree.list(key)
    }

    /** Geänderte Datei unter `data/`: [added] = neu angelegt, [old] = Stand in `HEAD`. */
    private class Changed(
        val path: String,
        val added: Boolean,
        val node: JsonNode,
        val old: JsonNode?,
    )

    private class Entry(
        val node: JsonNode,
        val dir: String,
        val added: Boolean,
    ) {
        val id = node.str("id")!!
        val factIds: List<String> =
            (node.list("basedOn") + node.list("steps").flatMap { it.list("basedOn") }).map { it.asText() }.distinct()
    }

    private class Link(
        val candidate: JsonNode,
        val verified: JsonNode?,
        located: JsonNode?,
    ) {
        /** Urteil aus `verified.yaml`; fehlt der Kandidat dort, gilt `nicht_auffindbar` aus `located.yaml`. */
        val verdict =
            verified.str("verdict") ?: located.str("status")?.takeIf { it == "nicht_auffindbar" } ?: "ohne Urteil"
    }

    /** `null`, wenn `verified.yaml` fehlt (dann gibt es nichts zu berichten). */
    fun build(
        root: Path,
        runId: String,
        runner: Runner = SystemRunner,
    ): String? {
        val dir = RunFiles.runDir(root, runId)
        if (!Files.exists(dir.resolve("verified.yaml"))) return null
        val triage = RunFiles.yaml.readTree(dir.resolve("triage.yaml").toFile())
        val sources = listFile(dir.resolve("sources.yaml"), "sources")
        val candidates = listFile(dir.resolve("candidates.yaml"), "candidates").sortedWith(CANDIDATE_ORDER)
        val verified = listFile(dir.resolve("verified.yaml"), "verified").associateBy { it.str("candidate") }
        val located = listFile(dir.resolve("located.yaml"), "results").associateBy { it.str("candidate") }
        val (facts, entries) = changes(root, runner)
        val allFacts = allFacts(root)

        fun version(source: String?) = sources.firstOrNull { it.str("id") == source }.str("newVersion") ?: "?"

        fun statementOf(l: Link) =
            norm((if (l.verdict == "teilweise") l.verified.str("suggestedStatement") else null) ?: l.candidate.str("statement"))
        val links = candidates.map { Link(it, verified[it.str("id")], located[it.str("id")]) }
        val accepted = links.filter { it.verdict == "belegt" || it.verdict == "teilweise" }
        val idToCandidate = factIdMap(dir)
        val byFact =
            facts.associate { f ->
                f.str("id")!! to
                    if (idToCandidate != null) {
                        accepted.firstOrNull { it.candidate.str("id") == idToCandidate[f.str("id")] }
                    } else {
                        accepted.firstOrNull { statementOf(it) == norm(f.str("statement")) }
                    }
            }

        fun locator(l: Link): JsonNode? =
            l.verified?.get("locator")?.takeIf { it.isObject } ?: located[l.candidate.str("id")]?.get("locator")?.takeIf { it.isObject }

        fun place(l: Link): String {
            val loc = locator(l)
            val kw = loc.str("keyword")
            val req = loc.str("requirement")?.let { it + (kw?.let { k -> " ($k)" } ?: "") }
            val text =
                listOfNotNull(
                    "${l.candidate.str("source")} ${version(l.candidate.str("source"))}",
                    loc.str("section")?.let { "Abschnitt $it" },
                    loc.str("page")?.let { "S. $it" },
                    req,
                ).joinToString(", ")
            return loc.str("link")?.let { "[${cell(text)}]($it)" } ?: cell(text)
        }

        val md = StringBuilder()
        md.append("## Prüfbericht\n\n")
        md.append("- **Modus:** ${triage.str("mode")} · **Bereich:** ${triage.str("area").orEmpty()} · **Lauf:** $runId\n")
        md
            .append("- **Quellen:** ")
            .append(
                sources
                    .joinToString(
                        "; ",
                    ) { "${it.str("id")} ${it.str("newVersion") ?: "?"} (abgerufen ${it.str("retrieved") ?: "?"})" }
                    .ifEmpty { "–" },
            ).append("\n")
        val verdicts = links.groupingBy { it.verdict }.eachCount()
        val allQuestions = links.flatMap { l -> l.verified.list("questions").map { l to it } }
        val answeredCount = allQuestions.count { isAnswered(it.second) }
        md.append(
            "- **Zahlen:** Kandidaten ${candidates.size} · belegt ${verdicts["belegt"] ?: 0} · teilweise ${verdicts["teilweise"] ?: 0} · " +
                "verworfen ${links.count { it.verdict in REJECTED }} · Gegenfragen ${allQuestions.size} " +
                "(beantwortet $answeredCount, Entscheidung ${allQuestions.size - answeredCount})\n\n",
        )

        // Was prüfen? Reihenfolge nach Gewicht: ohne Beleg, widersprüchlich, teilweise, offene Entscheidungen, Lücken, Vertrauen.
        val check = mutableListOf<String>()
        facts.filter { byFact[it.str("id")] == null }.forEach {
            val id = it.str("id")
            check +=
                "**$id** hat keinen Beleg in `verified.yaml` (Aussage passt zu keinem belegten Kandidaten): „${norm(it.str("statement"))}“"
        }
        facts.forEach { f ->
            val l = byFact[f.str("id")] ?: return@forEach
            if (statementOf(l) != norm(f.str("statement"))) {
                check +=
                    "**${f.str("id")}** Aussage weicht vom Kandidaten ${l.candidate.str("id")} ab: " +
                    "„${norm(f.str("statement"))}“ statt „${statementOf(l)}“"
            }
        }
        links.filter { it.verdict == "widersprüchlich" }.forEach {
            check += "**${it.candidate.str("id")}** ist widersprüchlich: ${norm(it.verified.str("reason"))}"
        }
        links.filter { it.verdict == "teilweise" }.forEach {
            check += "**${it.candidate.str("id")}** nur teilweise belegt, übernommen als: „${statementOf(it)}“"
        }
        allQuestions.filter { !isAnswered(it.second) }.forEach { (l, q) ->
            val missing = if (q.str("class") == "quelle_fehlt") "; Quelle fehlt: ${norm(q.str("answer"))}" else ""
            check += "Entscheidung zu **${l.candidate.str("id")}**: ${norm(q.str("q"))} (${blocking(q)}$missing)"
        }
        accepted.filter { locator(it)?.str("link") == null }.forEach {
            check +=
                "**${it.candidate.str("id")}** hat keinen Link zur Fundstelle"
        }
        entries.filter { it.node.str("status") == "bestätigt" }.forEach { e ->
            val facts4 = e.factIds.mapNotNull { byFact[it] }
            if (facts4.isEmpty() || facts4.none { locator(it)?.str("requirement") != null }) {
                check += "`${e.id}` ist `bestätigt`, aber kein Beleg nennt eine Anforderungs-ID"
            }
        }
        val coverage = CoverageReport.part(dir)
        check += coverage?.checks.orEmpty()
        check += proposalChecks(dir)
        check += effectChecks(links)
        val medium = accepted.filter { confidenceOf(it.candidate, located) == "mittel" }.map { it.candidate.str("id") }
        if (medium.isNotEmpty()) check += "Vertrauen „mittel“ (${medium.size}): ${medium.joinToString(", ")}"
        val multi = accepted.filter { located[it.candidate.str("id")].list("warnings").any { w -> w.asText() == MULTI_WARNING } }
        if (multi.isNotEmpty()) check += "Mögliche Mehrfachaussage bei ${multi.joinToString(", ") { it.candidate.str("id").orEmpty() }}"
        md.append("### Was prüfen?\n\n")
        if (check.isEmpty()) md.append("Nichts Auffälliges.\n\n") else md.append(check.joinToString("\n") { "- $it" }).append("\n\n")

        // Je Eintrag ein Block
        md.append("### Einträge\n\n")
        val used = mutableSetOf<String>()
        for (e in entries) {
            val label = if (e.added) "neu" else e.node.get("lastChange").str("type") ?: "geändert"
            val rows = mutableListOf<String>()
            val notes = mutableListOf<String>()
            for (fid in e.factIds) {
                used += fid
                val l = byFact[fid]
                val fact = allFacts[fid]
                val statement = cell(fact.str("statement") ?: "(Fakt nicht gefunden)")
                rows +=
                    if (l != null) {
                        "| $fid | $statement | ${place(l)} | „${cell(l.candidate.str("quote"))}“ | ${l.verdict} |"
                    } else {
                        "| $fid | $statement | – | – | Bestand, nicht in diesem Lauf geprüft |"
                    }
                if (l != null) {
                    l.verified.list("counterChecks").forEach {
                        notes +=
                            "Gegenprüfung: ${it.str("where")} ${it.str("effect")} (${norm(it.str("finding"))})"
                    }
                    l.verified.list("questions").forEach {
                        notes +=
                            if (isAnswered(it)) {
                                "Beantwortet: ${norm(it.str("q"))} → ${norm(it.str("answer"))}"
                            } else {
                                "Entscheidung: ${norm(it.str("q"))} (${blocking(it)})"
                            }
                    }
                }
            }
            val block =
                listOf("**`${e.id}` · ${e.node.str("name") ?: e.id}** ($label)", norm(e.node.str("summary")), "") +
                    listOf("| Fakt | Aussage | Fundstelle | Prüfzitat | Urteil |", "|---|---|---|---|---|") + rows + listOf("") +
                    notes.distinct() + listOf("- [ ] geprüft")
            md.append(block.joinToString("\n") { "> $it".trimEnd() }).append("\n\n")
        }
        if (entries.isEmpty()) md.append("Keine geänderten Modell-Einträge.\n\n")

        // Fakten ohne geänderten Eintrag
        val loose = facts.filter { it.str("id") !in used }
        if (loose.isNotEmpty()) {
            md.append("### Fakten ohne geänderten Eintrag\n\n| Fakt | Aussage | Fundstelle | Prüfzitat | Urteil |\n|---|---|---|---|---|\n")
            loose.forEach {
                val l = byFact[it.str("id")]
                md.append(
                    "| ${it.str("id")} | ${cell(it.str("statement"))} | ${l?.let(::place) ?: "–"} | ${l?.let { x ->
                        "„${cell(x.candidate.str("quote"))}“"
                    } ?: "–"} | ${l?.verdict ?: "ohne Beleg"} |\n",
                )
            }
            md.append("\n")
        }

        // Vom Agent beantwortet
        val answered = allQuestions.filter { isAnswered(it.second) }
        if (answered.isNotEmpty()) {
            md.append("### Vom Agent beantwortet\n\n")
            answered.forEach { (l, q) -> md.append("- **${l.candidate.str("id")}**: ${norm(q.str("q"))} → ${norm(q.str("answer"))}\n") }
            md.append("\n")
        }

        // Verworfen
        md.append("### Verworfen\n\n")
        val rejected = links.filter { it.verdict in REJECTED || it.verdict == "ohne Urteil" }
        if (rejected.isEmpty()) {
            md.append("Nichts verworfen.\n\n")
        } else {
            md.append("| Kandidat | Aussage | Urteil | Grund |\n|---|---|---|---|\n")
            rejected.forEach {
                val reason = it.verified.str("reason") ?: located[it.candidate.str("id")].str("reason") ?: "kein Urteil in verified.yaml"
                md.append("| ${it.candidate.str("id")} | ${cell(it.candidate.str("statement"))} | ${it.verdict} | ${cell(reason)} |\n")
            }
            md.append("\n")
        }

        coverage?.let { md.append(it.markdown) }
        md.append(followUpSection(links))

        // Offene Punkte
        md.append("### Offene Punkte\n\n")
        val open = sources.filter { it.str("status") == "unklar" }.map { "Quelle ${it.str("id")} übersprungen: ${norm(it.str("note"))}" }
        md
            .append(
                (open + "Fachliche Fragen und neue Dokumente stehen im Text oben (`proposal.md`).").joinToString("\n") { "- $it" },
            ).append("\n")
        return md.toString()
    }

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

    /** Erlaubte Werte für `effect` bei Gegenstellen (Skill `verify`). */
    val EFFECTS = listOf("bestätigt", "präzisiert", "schränkt ein", "widerspricht", "abweichende Fassung", "keiner")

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
        val bad = links.filter { l -> l.verified.list("counterChecks").any { it.str("effect") !in EFFECTS } }
        if (bad.isEmpty()) return emptyList()
        val values =
            bad.flatMap { l -> l.verified.list("counterChecks").map { it.str("effect") } }.filter { it !in EFFECTS }.distinct()
        val ids = bad.joinToString(", ") { it.candidate.str("id").orEmpty() }
        return listOf(
            "Gegenstellen mit `effect` außerhalb des festen Vokabulars (${bad.size}: $ids): " +
                values.joinToString(", ") { "„${it ?: "leer"}“" },
        )
    }

    /** `followUp` aus `verified.yaml`: Kandidat, Quelle, Abschnitt, Aussage; ohne Eintrag kein Abschnitt. */
    private fun followUpSection(links: List<Link>): String {
        val rows = links.flatMap { l -> l.verified.list("followUp").map { l to it } }
        if (rows.isEmpty()) return ""
        return "### Folgelauf\n\n" +
            rows.joinToString("\n", postfix = "\n\n") { (l, f) ->
                "- **${l.candidate.str(
                    "id",
                )}**: ${f.str("source") ?: "?"}, Abschnitt ${f.str("section") ?: "?"}: ${norm(f.str("statement"))}"
            }
    }

    /** Fakt-ID → Kandidat aus `fact-ids.yaml` (P-013); `null`, wenn die Datei fehlt (dann gilt der Vergleich über die Aussage). */
    private fun factIdMap(dir: Path): Map<String, String?>? {
        val file = dir.resolve("fact-ids.yaml")
        if (!Files.exists(file)) return null
        return listFile(file, "ids").associate { it.str("id")!! to it.str("candidate") }
    }

    /** Eine Frage gilt als beantwortet, wenn der Agent sie eingeordnet (`class: beantwortet`) und eine Antwort mit Fundstelle gegeben hat. */
    private const val MULTI_WARNING = "mehrere Aussagen?"

    /** Vertrauen aus `located.yaml`; Rückfall auf das Feld im Kandidaten (ältere Läufe). */
    private fun confidenceOf(
        candidate: JsonNode,
        located: Map<String?, JsonNode>,
    ) = located[candidate.str("id")].str("confidence") ?: candidate.str("confidence")

    private fun isAnswered(q: JsonNode) = q.str("class") == "beantwortet" && !q.str("answer").isNullOrBlank()

    private fun blocking(q: JsonNode) = if (q.str("blocking") in setOf("ja", "true")) "blockierend" else "nicht blockierend"

    private fun allFacts(root: Path): Map<String, JsonNode> {
        val dir = root.resolve("data/facts")
        if (!Files.isDirectory(dir)) return emptyMap()
        return Files
            .list(dir)
            .use { s -> s.filter { it.toString().endsWith(".yaml") }.toList() }
            .flatMap { listFile(it, "facts") }
            .associateBy { it.str("id")!! }
    }

    /** Neue oder geänderte Fakten und Modell-Einträge in `data/` gegenüber `HEAD` (Arbeitsbaum, auch ungetrackt). */
    private fun changes(
        root: Path,
        runner: Runner,
    ): Pair<List<JsonNode>, List<Entry>> {
        val status = runner.run(root, listOf("git", "-c", "core.quotepath=off", "status", "--porcelain", "-uall", "--", "data"))
        if (status.exit != 0) throw IOException("git status fehlgeschlagen: ${status.err.trim()}")
        val changed =
            status.out.lines().filter { it.length > 3 && it[0] != 'D' && it[1] != 'D' }.mapNotNull { line ->
                val path = line.substring(3).trim().trim('"')
                val file = root.resolve(path)
                if (!path.endsWith(".yaml") || !Files.isRegularFile(file)) return@mapNotNull null
                val old = runner.run(root, listOf("git", "show", "HEAD:$path")).takeIf { it.exit == 0 }?.out
                Changed(path, old == null, RunFiles.yaml.readTree(file.toFile()), old?.let { RunFiles.yaml.readTree(it) })
            }
        val facts =
            changed.filter { it.path.startsWith("data/facts/") }.flatMap { c ->
                val oldById =
                    c.old
                        ?.takeIf { it.isArray }
                        ?.associateBy { it.str("id") }
                        .orEmpty()
                c.node.filter { it.str("id") !in oldById || oldById[it.str("id")] != it }
            }
        val entries =
            changed
                .filter { it.path.startsWith("data/model/") && it.node.isObject && it.node.has("id") && it.node != it.old }
                .map { Entry(it.node, it.path.removePrefix("data/model/").substringBefore('/'), it.added) }
                .sortedBy { it.id }
        return facts to entries
    }
}
