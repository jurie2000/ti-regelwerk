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

/** Inhalt von `draft-report.yaml`: die Fakt-IDs, die in `data/` stehen (auch aus einem früheren Lauf), und die übersprungenen Kandidaten. */
data class DraftReport(
    val written: List<String>,
    val skipped: List<DraftSkipped>,
)

/**
 * `draft-facts`: schreibt die mechanischen Fakten nach `data/facts/<source>.yaml`, damit der `bearbeiter` sie nicht abschreibt.
 * Geschrieben wird ein Kandidat nur mit `change: neu` im Modus `neu`. In `spec` und `korrektur` verlangt das Schema eine `note`
 * in `lastChange`, die das Werkzeug nicht formuliert. Alles andere (`abweichend`, `gleich`, Aussage über [MAX_STATEMENT] Zeichen,
 * doppelte oder mit anderer Aussage vorhandene ID) bleibt Urteil des Agenten und steht mit Grund im Report. Der Bestand bleibt
 * unverändert. Eine Wiederholung schreibt nichts doppelt und meldet einen schon geschriebenen Fakt mit gleicher Aussage wieder als
 * `written`. Aussage, `locator` und IDs kommen unverändert aus dem Lauf; `status` setzt das Werkzeug nie.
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
        val existing = mutableMapOf<String, Map<String, String>>()
        val seen = mutableSetOf<String>()
        for (entry in ids.ids) {
            // Quelle und ID gehen in Dateipfad und Text: fact-ids.yaml ist eine Eingabedatei, auch wenn ein Werkzeug sie schreibt.
            require(RunFiles.SOURCE_ID.matches(entry.source)) { "${AssignIds.OUTPUT}: ${entry.candidate}: ungültige Quellen-ID" }
            require(AssignIds.FACT_ID.matches(entry.id)) { "${AssignIds.OUTPUT}: ${entry.candidate}: ungültige Fakt-ID" }
            val candidate = kept[entry.candidate]
            require(candidate == null || candidate.source == entry.source) {
                "${AssignIds.OUTPUT}: ${entry.candidate}: Quelle weicht von candidates.yaml ab"
            }
            val reason =
                when {
                    candidate == null -> "kein belegter Kandidat"
                    !seen.add(entry.id) -> "ID doppelt"
                    else -> skipReason(mode, entry, candidate)
                }
            if (candidate == null || reason != null) {
                skipped += DraftSkipped(entry.candidate, entry.id, requireNotNull(reason))
                continue
            }
            val have = existing.getOrPut(entry.source) { statementsIn(root.resolve("data/facts/${entry.source}.yaml")) }[entry.id]
            when (have) {
                null -> {
                    blocks.getOrPut(entry.source) { StringBuilder() }.append(block(entry.id, candidate, date))
                    written += entry.id
                }
                candidate.statement -> written += entry.id
                else -> skipped += DraftSkipped(entry.candidate, entry.id, "vorhanden")
            }
        }
        replace(blocks.mapKeys { root.resolve("data/facts/${it.key}.yaml") }.mapValues { it.value.toString() })
        val report = DraftReport(written, skipped)
        RunFiles.writeYaml(dir.resolve(OUTPUT), report)
        return report
    }

    /** Grund, den Kandidaten nicht zu schreiben; `null`, wenn er geschrieben wird. */
    private fun skipReason(
        mode: String,
        entry: FactIdEntry,
        candidate: KeptCandidate,
    ): String? =
        when {
            entry.change == "gleich" -> "gleich"
            entry.change == "abweichend" -> "abweichend"
            entry.change != "neu" -> "change ${entry.change} unbekannt"
            mode == "spec" -> "spec (lastChange braucht note)"
            mode == "korrektur" -> "korrektur (Lücke)"
            candidate.statement.length > MAX_STATEMENT -> "zu lang"
            else -> null
        }

    /** ID und übernommene Aussage der Fakten in [file]; leer, wenn es sie nicht gibt. */
    private fun statementsIn(file: Path): Map<String, String> =
        if (Files.exists(file)) {
            KeptCandidates
                .list(file, "facts")
                .mapNotNull { n ->
                    n.str("id")?.let { it to KeptCandidates.norm(n.str("statement")) }
                }.toMap()
        } else {
            emptyMap()
        }

    /** Ein Fakt in der Feldreihenfolge von `rules/daten.md`, im Stil der vorhandenen Dateien. */
    internal fun block(
        id: String,
        c: KeptCandidate,
        date: LocalDate,
    ): String =
        buildString {
            appendLine("- id: $id")
            appendLine("  source: ${c.source}")
            appendLine("  section: ${quoted(c.section)}")
            appendLine("  statement: ${scalar(c.statement)}")
            locator(c.locator)?.let { appendLine("  locator: $it") }
            appendLine("  revision: 1")
            appendLine("  lastChange: {type: neu, date: $date}")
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

    /** Hängt je Datei den neuen Text an: erst alle Temp-Dateien vorbereiten, dann ersetzen; bei einem Fehler bleibt kein Rest zurück. */
    private fun replace(additions: Map<Path, String>) {
        val prepared = mutableListOf<Pair<Path, Path>>()
        try {
            for ((file, text) in additions) {
                val old = if (Files.exists(file)) Files.readString(file) else ""
                val glue = if (old.isEmpty() || old.endsWith("\n")) "" else "\n"
                Files.createDirectories(file.parent)
                val tmp = Files.createTempFile(file.parent, file.fileName.toString(), ".tmp")
                prepared += tmp to file
                Files.writeString(tmp, old + glue + text)
            }
            for ((tmp, file) in prepared) Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            prepared.forEach { Files.deleteIfExists(it.first) }
        }
    }
}
