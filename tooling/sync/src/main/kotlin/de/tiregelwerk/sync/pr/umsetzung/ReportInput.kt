package de.tiregelwerk.sync.pr.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.extract.pruefung.CoverageReport
import de.tiregelwerk.sync.extract.umsetzung.PackagesReport
import de.tiregelwerk.sync.gemeinsam.umsetzung.NaturalOrder
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.listAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.Verdicts
import de.tiregelwerk.sync.propose.umsetzung.AssignIds
import de.tiregelwerk.sync.triage.pruefung.triage
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** Eingaben des Prüfberichts: Lauf-Dateien und Diff von `data/` gegen `HEAD`. Die Darstellung macht [Report]. */
internal object ReportInput {
    /** Das LLM liefert Kandidaten in wechselnder Reihenfolge; der Bericht ordnet sie fest nach ID. */
    private val CANDIDATE_ORDER = compareBy<JsonNode, String>(NaturalOrder) { it.str("id").orEmpty() }

    private val WS = Regex("\\s+")

    fun norm(s: String?) = s.orEmpty().replace(WS, " ").trim()

    fun cell(s: String?) = norm(s).replace("|", "\\|")

    private val MARKDOWN = Regex("[\\[\\]()<>!@`]")

    /** Freitext des LLM im Prüfbericht und PR-Text: Links, Bilder, HTML und Erwähnungen werden zu reinem Text. */
    fun inline(s: String?) = cell(s).replace(MARKDOWN) { "\\" + it.value }

    fun listFile(
        file: Path,
        key: String,
    ): List<JsonNode> {
        if (!Files.exists(file)) return emptyList()
        val tree = RunFiles.yaml.readTree(file.toFile())
        return tree.listAt(key).orEmpty()
    }

    /** Geänderte Datei unter `data/`: [added] = neu angelegt, [old] = Stand in `HEAD`. */
    private class Changed(
        val path: String,
        val added: Boolean,
        val node: JsonNode,
        val old: JsonNode?,
    )

    class Entry(
        val node: JsonNode,
        val dir: String,
        val added: Boolean,
    ) {
        val id = node.str("id")!!
        val factIds: List<String> =
            (node.list("basedOn") + node.list("steps").flatMap { it.list("basedOn") }).map { it.asText() }.distinct()
    }

    class Link(
        val candidate: JsonNode,
        val verified: JsonNode?,
        located: JsonNode?,
    ) {
        /** Urteil aus `verified.yaml`; fehlt der Kandidat dort, gilt `nicht_auffindbar` aus `located.yaml`. */
        val verdict =
            verified.str("verdict") ?: located.str("status")?.takeIf { it == "nicht_auffindbar" } ?: "ohne Urteil"
    }

    /** Eingaben eines Laufs, einmal geladen; jeder Abschnitt des Berichts liest daraus. */
    class Inputs(
        val runId: String,
        val dir: Path,
        val triage: JsonNode,
        val sources: List<JsonNode>,
        val candidates: List<JsonNode>,
        val located: Map<String?, JsonNode>,
        val facts: List<JsonNode>,
        val entries: List<Entry>,
        val allFacts: Map<String, JsonNode>,
        verified: Map<String?, JsonNode>,
        idToCandidate: Map<String, String?>?,
    ) {
        val links = candidates.map { Link(it, verified[it.str("id")], located[it.str("id")]) }
        val accepted = links.filter { it.verdict in Verdicts.KEPT }
        val questions = links.flatMap { l -> l.verified.list("questions").map { l to it } }
        val coverage = CoverageReport.part(dir)
        val packages = PackagesReport.part(dir)

        /** Fakt-ID → belegter Kandidat: über `fact-ids.yaml`, sonst über die gleiche Aussage. */
        val byFact: Map<String, Link?> =
            facts.associate { f ->
                f.str("id")!! to
                    if (idToCandidate != null) {
                        accepted.firstOrNull { it.candidate.str("id") == idToCandidate[f.str("id")] }
                    } else {
                        accepted.firstOrNull { statementOf(it) == norm(f.str("statement")) }
                    }
            }

        fun statementOf(l: Link) =
            norm(Verdicts.adoptedStatement(l.verdict, l.candidate.str("statement"), l.verified.str("suggestedStatement")))

        fun locator(l: Link): JsonNode? =
            l.verified?.get("locator")?.takeIf { it.isObject } ?: located[l.candidate.str("id")]?.get("locator")?.takeIf { it.isObject }

        private fun version(source: String?) = sources.firstOrNull { it.str("id") == source }.str("newVersion") ?: "?"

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
    }

    fun load(
        root: Path,
        runId: String,
        dir: Path,
        runner: Runner,
    ): Inputs {
        val (facts, entries) = changes(root, runner)
        return Inputs(
            runId = runId,
            dir = dir,
            triage = RunFiles.yaml.readTree(dir.resolve("triage.yaml").toFile()),
            sources = listFile(dir.resolve("sources.yaml"), "sources"),
            candidates = listFile(dir.resolve("candidates.yaml"), "candidates").sortedWith(CANDIDATE_ORDER),
            located = listFile(dir.resolve("located.yaml"), "results").associateBy { it.str("candidate") },
            facts = facts,
            entries = entries,
            allFacts = allFacts(root),
            verified = listFile(dir.resolve("verified.yaml"), "verified").associateBy { it.str("candidate") },
            idToCandidate = factIdMap(dir),
        )
    }

    /** Fakt-ID → Kandidat aus `fact-ids.yaml` (P-013); `null`, wenn die Datei fehlt (dann gilt der Vergleich über die Aussage). */
    private fun factIdMap(dir: Path): Map<String, String?>? {
        val file = dir.resolve(AssignIds.OUTPUT)
        if (!Files.exists(file)) return null
        return listFile(file, "ids").associate { it.str("id")!! to it.str("candidate") }
    }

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
