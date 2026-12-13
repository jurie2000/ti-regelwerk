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

/** Inhalt von `draft-report.yaml`: die geschriebenen Fakt-IDs und die übersprungenen Kandidaten. */
data class DraftReport(
    val written: List<String>,
    val skipped: List<DraftSkipped>,
)

/**
 * `draft-facts`: schreibt die mechanischen Fakten nach `data/facts/<source>.yaml`, damit der `bearbeiter` sie nicht abschreibt.
 * Geschrieben wird ein Kandidat nur mit `change: neu` im Modus `neu` oder im Modus `spec` bei neuer Quellversion. Alles andere
 * (`abweichend`, `gleich`, Lücke im Modus `korrektur`, `spec` ohne neue Version, Aussage über [MAX_STATEMENT] Zeichen,
 * ID schon vorhanden) bleibt Urteil des Agenten und steht mit Grund im Report. Der Bestand bleibt unverändert, eine Wiederholung
 * schreibt nichts doppelt. Aussage, `locator` und IDs kommen unverändert aus dem Lauf; `status` setzt das Werkzeug nie.
 */
object DraftFacts {
    /** Ausgabedatei im Lauf; Skill `propose` und Agent `bearbeiter` lesen sie. */
    const val OUTPUT = "draft-report.yaml"

    /** Obergrenze der Aussage (`rules/daten.md`, Lint); längere schreibt das Werkzeug nicht. */
    const val MAX_STATEMENT = 300

    private val FACT_ID = Regex("F-[A-Z0-9]{2,8}-[0-9]{3,}")
    private val PLAIN = Regex("""[\p{L}\p{N}][^\n"#:]*""")

    /** Im `locator` stehen `requirement` und `keyword` wie in `data/` ohne Anführungszeichen (Kennungen ohne Sonderzeichen), der Rest in Anführungszeichen. */
    private val CODES = setOf("requirement", "keyword")
    private val CODE = Regex("[A-Za-z0-9_-]+( [A-Za-z0-9_-]+)*")
    private val SPECIAL = setOf("true", "false", "null", "yes", "no", "on", "off", "y", "n", "~")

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

        val written = mutableListOf<String>()
        val skipped = mutableListOf<DraftSkipped>()
        val blocks = linkedMapOf<String, StringBuilder>()
        val known = mutableMapOf<String, Set<String>>()
        for (entry in ids.ids) {
            // Quelle und ID gehen in Dateipfad und Text: fact-ids.yaml ist eine Eingabedatei, auch wenn ein Werkzeug sie schreibt.
            require(RunFiles.SOURCE_ID.matches(entry.source)) { "${AssignIds.OUTPUT}: ${entry.candidate}: ungültige Quellen-ID" }
            require(FACT_ID.matches(entry.id)) { "${AssignIds.OUTPUT}: ${entry.candidate}: ungültige Fakt-ID" }
            val candidate = kept[entry.candidate]
            require(candidate == null || candidate.source == entry.source) {
                "${AssignIds.OUTPUT}: ${entry.candidate}: Quelle weicht von candidates.yaml ab"
            }
            val reason = if (candidate == null) "kein belegter Kandidat" else skip(root, dir, mode, entry, candidate, known)
            if (candidate == null || reason != null) {
                skipped += DraftSkipped(entry.candidate, entry.id, requireNotNull(reason))
                continue
            }
            blocks.getOrPut(entry.source) { StringBuilder() }.append(block(entry.id, candidate, mode, date))
            written += entry.id
        }
        for ((source, text) in blocks) append(root.resolve("data/facts/$source.yaml"), text.toString())
        val report = DraftReport(written, skipped)
        RunFiles.writeYaml(dir.resolve(OUTPUT), report)
        return report
    }

    /** Grund, den Kandidaten nicht zu schreiben; `null`, wenn er geschrieben wird. */
    private fun skip(
        root: Path,
        dir: Path,
        mode: String,
        entry: FactIdEntry,
        candidate: KeptCandidate,
        known: MutableMap<String, Set<String>>,
    ): String? {
        val existing = known.getOrPut(entry.source) { idsIn(root.resolve("data/facts/${entry.source}.yaml")) }
        return when {
            entry.change == "gleich" -> "gleich"
            entry.change == "abweichend" -> "abweichend"
            entry.change != "neu" -> "change ${entry.change} unbekannt"
            mode == "korrektur" -> "korrektur (Lücke)"
            mode == "spec" && SourceVersions.same(dir, entry.source) -> "spec ohne neue Version"
            candidate.statement.length > MAX_STATEMENT -> "zu lang"
            entry.id in existing -> "vorhanden"
            else -> null
        }
    }

    private fun idsIn(file: Path): Set<String> =
        if (Files.exists(file)) KeptCandidates.list(file, "facts").mapNotNull { it.str("id") }.toSet() else emptySet()

    /** Ein Fakt in der Feldreihenfolge von `rules/daten.md`, im Stil der vorhandenen Dateien. */
    internal fun block(
        id: String,
        c: KeptCandidate,
        mode: String,
        date: LocalDate,
    ): String =
        buildString {
            appendLine("- id: $id")
            appendLine("  source: ${c.source}")
            appendLine("  section: ${quoted(c.section)}")
            appendLine("  statement: ${scalar(c.statement)}")
            locator(c.locator)?.let { appendLine("  locator: $it") }
            appendLine("  revision: 1")
            appendLine("  lastChange: {type: $mode, date: $date}")
        }

    private fun locator(node: JsonNode?): String? {
        val parts =
            LOCATOR_FIELDS.mapNotNull { field ->
                val v = node?.get(field)?.takeUnless { it.isNull || it.isMissingNode } ?: return@mapNotNull null
                "$field: " + if (v.isIntegralNumber || field in CODES && CODE.matches(v.asText())) v.asText() else quoted(v.asText())
            }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(prefix = "{", postfix = "}")
    }

    private fun quoted(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    /** Aussage ohne Anführungszeichen, wenn YAML sie unverändert als Text liest; sonst in Anführungszeichen. */
    internal fun scalar(s: String) = if (PLAIN.matches(s) && !s.endsWith(":") && s.lowercase() !in SPECIAL) s else quoted(s)

    private fun append(
        file: Path,
        text: String,
    ) {
        val old = if (Files.exists(file)) Files.readString(file) else ""
        val glue = if (old.isEmpty() || old.endsWith("\n")) "" else "\n"
        Files.createDirectories(file.parent)
        val tmp = Files.createTempFile(file.parent, file.fileName.toString(), ".tmp")
        try {
            Files.writeString(tmp, old + glue + text)
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }
}
