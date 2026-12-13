package de.tiregelwerk.sync.propose.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import de.tiregelwerk.sync.verify.pruefung.LOCATOR_FIELDS
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDate

/** Ein nicht geschriebener Kandidat in `draft-report.yaml`: [reason] sagt, warum der `bearbeiter` ihn selbst entscheidet. */
data class DraftSkipped(
    val candidate: String,
    val id: String,
    val reason: String,
)

/**
 * Inhalt von `draft-report.yaml`: [written] sind die neuen Fakt-IDs, die in `data/` stehen (auch aus einem früheren Lauf),
 * [retired] die alten Fakten, die dort `entfallen` sind (Modus `spec`), [skipped] die übersprungenen Kandidaten.
 */
data class DraftReport(
    val written: List<String>,
    val skipped: List<DraftSkipped>,
    val retired: List<String> = emptyList(),
)

/**
 * `draft-facts`: schreibt die mechanischen Fakten nach `data/facts/<source>.yaml`, damit der `bearbeiter` sie nicht abschreibt.
 * - Modus `neu`: `change: neu`.
 * - Modus `spec`, neue Version der Quelle: `change: neu` mit Hinweis in `lastChange.note`; bei `abweichend` ein neuer Fakt mit
 *   `newId` und der alte Fakt bekommt `status: entfallen`, `revision` +1 und `lastChange` (`type: spec`, `note`).
 * - Modus `korrektur`: `change: neu` aus einer Quelle, die `sources.yaml` als `unverändert` führt und die in `scope.yaml` steht, als
 *   Lücke (Entwurf: passt ein Fakt nicht zu `area` und `keywords`, streicht ihn der Agent).
 * Alles andere (`abweichend` in `korrektur`, `gleich`, `spec` ohne neue Version, Aussage über [MAX_STATEMENT] Zeichen, doppelte
 * oder mit anderer Aussage vorhandene ID) bleibt Urteil des Agenten und steht mit Grund im Report. Die `note` ist ein fester Text
 * je Fall. Eine Wiederholung schreibt nichts doppelt und meldet einen schon geschriebenen Fakt mit gleicher Aussage wieder als
 * `written`. Aussage, `locator` und IDs kommen unverändert aus dem Lauf; `status` setzt das Werkzeug nur für `entfallen`.
 * Alle Eingaben werden geprüft, bevor eine Datei entsteht; die Dateien werden vorbereitet und erst dann ersetzt.
 */
object DraftFacts {
    /** Ausgabedatei im Lauf; Skill `propose` und Agent `bearbeiter` lesen sie. */
    const val OUTPUT = "draft-report.yaml"

    /** Obergrenze der Aussage (`rules/daten.md`, Lint); längere schreibt das Werkzeug nicht. */
    const val MAX_STATEMENT = 300

    /** Aussagen, die YAML unverändert als Text liest: Buchstabe am Anfang, kein Rand-Leerraum, keine Zeichen mit Sonderbedeutung. */
    private val PLAIN = Regex("""\p{L}[^\p{Cc}\u2028\u2029"#:]*""")
    private val SPECIAL = setOf("true", "false", "null", "yes", "no", "on", "off", "y", "n")

    /** Im `locator` stehen `requirement` und `keyword` wie in `data/` ohne Anführungszeichen (Kennungen ohne Sonderzeichen), der Rest in Anführungszeichen. */
    private val CODES = setOf("requirement", "keyword")
    private val CODE = Regex("[A-Za-z0-9_-]+( [A-Za-z0-9_-]+)*")

    /** Eine `note` steht ohne Anführungszeichen in der Flow-Map; die festen Texte und die Versionen (höchstens 40 Zeichen) bestehen nur aus diesen Zeichen. */
    private val NOTE_PLAIN = Regex("""\p{L}[\p{L}\p{N} ._+\-]*""")
    private val REVISION = Regex("  revision: (\\d+)")

    private const val GAP_NOTE = "Lücke aus unveränderter Quelle gefüllt."

    /** Entscheidung je Eintrag aus `fact-ids.yaml`. */
    private sealed interface Decision

    private class Skip(
        val reason: String,
    ) : Decision

    /** Schreibt den Fakt [id]; mit [retire] wird zusätzlich der alte Fakt `entfallen`. */
    private class Write(
        val id: String,
        val type: String,
        val note: String?,
        val retire: Retire? = null,
    ) : Decision

    private class Retire(
        val id: String,
        val note: String,
    )

    /** Die Änderungen an einer Fakt-Datei: erst die alten Fakten `entfallen` setzen, dann die neuen Blöcke anhängen. */
    private class FileChange {
        val retires = mutableListOf<Retire>()
        val blocks = StringBuilder()
    }

    /** `status` und Aussage eines Fakts in `data/`. */
    private class Existing(
        val statement: String,
        val status: String?,
    )

    /** Liest den Lauf unter [root], schreibt die Fakten und `draft-report.yaml`; [date] ist das `lastChange.date`. */
    fun run(
        root: Path,
        runId: String,
        date: LocalDate = LocalDate.now(),
    ): DraftReport {
        val dir = RunFiles.runDir(root, runId)
        val idsFile = dir.resolve(AssignIds.OUTPUT)
        require(Files.exists(idsFile)) { "${AssignIds.OUTPUT} fehlt (erst assign-ids ausführen)" }
        val mode = RunFiles.mode(RunFiles.auftrag(dir.resolve(RunFiles.AUFTRAG)))
        val ids = RunFiles.yaml.readValue(idsFile.toFile(), FactIds::class.java)
        val kept = KeptCandidates.read(dir, requireLocated = false).associateBy { it.id }
        val sources = lazy { SourceVersions.read(dir.resolve("sources.yaml")) }
        val scope = lazy { SourceVersions.read(dir.resolve("scope.yaml")) }

        val written = mutableListOf<String>()
        val retired = mutableListOf<String>()
        val skipped = mutableListOf<DraftSkipped>()
        val changes = linkedMapOf<String, FileChange>()
        val existing = mutableMapOf<String, Map<String, Existing>>()
        val seen = mutableSetOf<String>()
        for (entry in ids.ids) {
            // Quelle und ID gehen in Dateipfad und Text: fact-ids.yaml ist eine Eingabedatei, auch wenn ein Werkzeug sie schreibt.
            require(RunFiles.SOURCE_ID.matches(entry.source)) { "${AssignIds.OUTPUT}: ${entry.candidate}: ungültige Quellen-ID" }
            require(AssignIds.FACT_ID.matches(entry.id)) { "${AssignIds.OUTPUT}: ${entry.candidate}: ungültige Fakt-ID" }
            require(entry.newId == null || AssignIds.FACT_ID.matches(entry.newId)) {
                "${AssignIds.OUTPUT}: ${entry.candidate}: ungültige neue Fakt-ID"
            }
            val candidate = kept[entry.candidate]
            require(candidate == null || candidate.source == entry.source) {
                "${AssignIds.OUTPUT}: ${entry.candidate}: Quelle weicht von candidates.yaml ab"
            }
            val decision =
                when {
                    candidate == null -> Skip("kein belegter Kandidat")
                    else -> decide(mode, entry, candidate, sources, scope)
                }
            if (candidate == null || decision is Skip) {
                skipped += DraftSkipped(entry.candidate, entry.id, (decision as Skip).reason)
                continue
            }
            decision as Write
            if (!seen.add(decision.id)) {
                skipped += DraftSkipped(entry.candidate, decision.id, "ID doppelt")
                continue
            }
            if (decision.retire != null && decision.retire.id in retired) {
                skipped += DraftSkipped(entry.candidate, decision.id, "alter Fakt doppelt")
                continue
            }
            val facts = existing.getOrPut(entry.source) { factsIn(root.resolve("data/facts/${entry.source}.yaml")) }
            val change = changes.getOrPut(entry.source) { FileChange() }
            when (facts[decision.id]?.statement) {
                null -> {
                    change.blocks.append(block(decision.id, candidate, decision.type, decision.note, date))
                    written += decision.id
                }
                candidate.statement -> written += decision.id
                else -> {
                    skipped += DraftSkipped(entry.candidate, decision.id, "vorhanden")
                    continue
                }
            }
            decision.retire?.let { old ->
                val oldFact =
                    requireNotNull(facts[old.id]) { "${entry.candidate}: alter Fakt ${old.id} fehlt in data/facts/${entry.source}.yaml" }
                if (oldFact.status != "entfallen") change.retires += old
                retired += old.id
            }
        }
        replace(changes.mapKeys { root.resolve("data/facts/${it.key}.yaml") }, date)
        val report = DraftReport(written, skipped, retired)
        RunFiles.writeYaml(dir.resolve(OUTPUT), report)
        return report
    }

    /** Was mit dem Kandidaten geschieht: schreiben (mit `type` und `note`) oder überspringen mit Grund. */
    private fun decide(
        mode: String,
        entry: FactIdEntry,
        candidate: KeptCandidate,
        sources: Lazy<JsonNode?>,
        scope: Lazy<JsonNode?>,
    ): Decision {
        val decision =
            when {
                entry.change == "gleich" -> Skip("gleich")
                entry.change != "neu" && entry.change != "abweichend" -> Skip("change ${entry.change} unbekannt")
                mode == "neu" -> if (entry.change == "neu") Write(entry.id, "neu", null) else Skip("abweichend")
                mode == "spec" -> spec(entry, sources)
                else -> gap(entry, sources, scope)
            }
        return if (decision is Write && candidate.statement.length > MAX_STATEMENT) Skip("zu lang") else decision
    }

    private fun spec(
        entry: FactIdEntry,
        sources: Lazy<JsonNode?>,
    ): Decision {
        if (SourceVersions.same(sources.value, entry.source)) return Skip("spec ohne neue Version")
        val version =
            SourceVersions.newVersion(sources.value, entry.source)?.let { "Version $it" } ?: return Skip("Version der Quelle unklar")
        if (entry.change == "neu") return Write(entry.id, "spec", "Aus $version übernommen.")
        val newId = requireNotNull(entry.newId) { "${AssignIds.OUTPUT}: ${entry.candidate}: newId fehlt bei abweichend" }
        require(newId != entry.id) { "${AssignIds.OUTPUT}: ${entry.candidate}: newId gleich id" }
        return Write(newId, "spec", "Ersetzt ${entry.id} in $version.", Retire(entry.id, "Ersetzt durch $newId in $version."))
    }

    private fun gap(
        entry: FactIdEntry,
        sources: Lazy<JsonNode?>,
        scope: Lazy<JsonNode?>,
    ): Decision =
        when {
            entry.change != "neu" -> Skip("abweichend")
            SourceVersions.status(sources.value, entry.source) != "unverändert" -> Skip("Quelle nicht unverändert")
            !SourceVersions.inScope(scope.value, entry.source) -> Skip("Quelle nicht im Scope")
            else -> Write(entry.id, "korrektur", GAP_NOTE)
        }

    /** ID, Aussage und `status` der Fakten in [file]; leer, wenn es sie nicht gibt. */
    private fun factsIn(file: Path): Map<String, Existing> =
        if (Files.exists(file)) {
            KeptCandidates
                .list(file, "facts")
                .mapNotNull { n -> n.str("id")?.let { it to Existing(KeptCandidates.norm(n.str("statement")), n.str("status")) } }
                .toMap()
        } else {
            emptyMap()
        }

    /** Ein Fakt in der Feldreihenfolge von `rules/daten.md`, im Stil der vorhandenen Dateien. */
    internal fun block(
        id: String,
        c: KeptCandidate,
        type: String,
        note: String?,
        date: LocalDate,
    ): String =
        buildString {
            appendLine("- id: $id")
            appendLine("  source: ${c.source}")
            appendLine("  section: ${quoted(c.section)}")
            appendLine("  statement: ${scalar(c.statement)}")
            locator(c.locator)?.let { appendLine("  locator: $it") }
            appendLine("  revision: 1")
            appendLine("  lastChange: ${lastChange(type, date, note)}")
        }

    private fun lastChange(
        type: String,
        date: LocalDate,
        note: String?,
    ): String {
        require(note == null || NOTE_PLAIN.matches(note)) { "note enthält Zeichen, die das Werkzeug nicht schreibt" }
        return "{type: $type, date: $date${note?.let { ", note: $it" } ?: ""}}"
    }

    /**
     * Setzt den Fakt [id] in [text] auf `status: entfallen` (`revision` +1, `lastChange` mit `type: spec`); `null`, wenn er schon so
     * steht. Nur ein Block in der Form, die der Lint verlangt, wird geändert; sonst Fehler, bevor eine Datei entsteht.
     */
    internal fun retire(
        text: String,
        id: String,
        note: String,
        date: LocalDate,
    ): String? {
        val lines = text.split("\n").toMutableList()
        val start = lines.indexOf("- id: $id")
        require(start >= 0) { "alter Fakt $id fehlt" }
        val end = (start + 1 until lines.size).firstOrNull { lines[it].startsWith("- ") } ?: lines.size
        val block = lines.subList(start, end).toMutableList()
        val status = block.indexOfFirst { it.startsWith("  status:") }
        if (status >= 0 && block[status].substringAfter(':').trim().trim('"', '\'') == "entfallen") return null
        val revision = block.indexOfFirst { REVISION.matches(it) }
        val change = block.indexOfFirst { it.startsWith("  lastChange: {") && it.endsWith("}") }
        val statement = block.indexOfFirst { it.startsWith("  statement:") }
        require(
            statement >= 0 &&
                revision > statement &&
                change > revision &&
                block.count { REVISION.matches(it) } == 1 &&
                block.count { it.startsWith("  lastChange:") } == 1,
        ) { "alter Fakt $id: Block hat nicht die erwartete Form" }
        block[change] = "  lastChange: ${lastChange("spec", date, note)}"
        block[revision] = "  revision: ${REVISION.matchEntire(block[revision])!!.groupValues[1].toInt() + 1}"
        if (status >= 0) {
            block[status] = "  status: entfallen"
        } else {
            val at = block.indexOfFirst { it.startsWith("  locator:") }.takeIf { it >= 0 } ?: revision
            block.add(at, "  status: entfallen")
        }
        lines.subList(start, end).clear()
        lines.addAll(start, block)
        return lines.joinToString("\n")
    }

    private fun locator(node: JsonNode?): String? {
        val parts =
            LOCATOR_FIELDS.mapNotNull { field ->
                val v = node?.get(field)?.takeUnless { it.isNull || it.isMissingNode } ?: return@mapNotNull null
                "$field: " + if (v.isIntegralNumber || field in CODES && CODE.matches(v.asText())) v.asText() else quoted(v.asText())
            }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(prefix = "{", postfix = "}")
    }

    internal fun quoted(s: String) =
        buildString {
            append('"')
            for (c in s) {
                when {
                    c == '\\' -> append("\\\\")
                    c == '"' -> append("\\\"")
                    c == '\n' -> append("\\n")
                    c == '\r' -> append("\\r")
                    c == '\t' -> append("\\t")
                    c.isISOControl() || c == '\u2028' || c == '\u2029' -> append("\\u%04x".format(c.code))
                    else -> append(c)
                }
            }
            append('"')
        }

    /** Aussage ohne Anführungszeichen, wenn YAML sie unverändert als Text liest; sonst in Anführungszeichen. */
    internal fun scalar(s: String) = if (PLAIN.matches(s) && s == s.trim() && s.lowercase() !in SPECIAL) s else quoted(s)

    /** Ändert je Datei die alten Fakten und hängt die neuen an: erst alle Temp-Dateien vorbereiten, dann ersetzen; bei einem Fehler bleibt kein Rest zurück. */
    private fun replace(
        changes: Map<Path, FileChange>,
        date: LocalDate,
    ) {
        val prepared = mutableListOf<Pair<Path, Path>>()
        try {
            for ((file, change) in changes) {
                if (change.retires.isEmpty() && change.blocks.isEmpty()) continue
                var text = if (Files.exists(file)) Files.readString(file) else ""
                for (old in change.retires) text = retire(text, old.id, old.note, date) ?: text
                val glue = if (text.isEmpty() || text.endsWith("\n")) "" else "\n"
                Files.createDirectories(file.parent)
                val tmp = Files.createTempFile(file.parent, file.fileName.toString(), ".tmp")
                prepared += tmp to file
                Files.writeString(tmp, text + glue + change.blocks)
            }
            for ((tmp, file) in prepared) Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            prepared.forEach { Files.deleteIfExists(it.first) }
        }
    }
}
