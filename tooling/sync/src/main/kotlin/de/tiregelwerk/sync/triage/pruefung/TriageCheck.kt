package de.tiregelwerk.sync.triage.pruefung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.model.Catalog
import de.tiregelwerk.sync.discover.pruefung.selection
import de.tiregelwerk.sync.gemeinsam.pruefung.CheckContext
import de.tiregelwerk.sync.gemeinsam.pruefung.textAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.Catalogs
import de.tiregelwerk.sync.gemeinsam.umsetzung.MODES
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.texts
import de.tiregelwerk.sync.triage.umsetzung.Triage
import de.tiregelwerk.sync.triage.umsetzung.TriageDerivation
import java.nio.file.Files

/**
 * Prüft `triage.yaml`; liegt schon eine Auswahl vor, auch diese (`SelectionCheck`). Mit [gegenAuftrag] zusätzlich der
 * Inhalt gegen den Auftrag (`state.json`) und `data/` (`check --step triage`). Fehlt eine der beiden Eingaben, ist das ein
 * Dateifehler. Die Aufrufe aus `scope` und dem Trockenlauf prüfen nur den Aufbau.
 */
internal fun CheckContext.triage(gegenAuftrag: Boolean = false) {
    val triage = read("triage.yaml") ?: return
    triageFields(triage)
    if (gegenAuftrag && triage.textAt("question") == null) triageContent(triage)
    if (Files.exists(dir.resolve("selection.yaml"))) selection(triage.textAt("mode"))
}

private fun CheckContext.triageFields(triage: JsonNode) {
    if (triage.textAt("question") == null && triage.textAt("mode") !in MODES) {
        out += "triage.yaml: mode muss neu, spec oder korrektur sein (ist: ${show(triage.textAt("mode"))})"
    }
    listOf("keywords", "sourceHints", "ids")
        .filter { triage.hasNonNull(it) && !triage[it].isArray }
        .forEach { out += "triage.yaml: $it muss eine Liste sein" }
}

/** Inhalt ohne gesetzte `question`: gegen den Auftrag und die Quellen in `data/`. */
private fun CheckContext.triageContent(triage: JsonNode) {
    val data = Catalogs.load(root)
    triageAgainstAuftrag(triage, Triage.derive(Triage.auftrag(dir), data))
    if (triage.textAt("area") == null) out += "triage.yaml: area fehlt (ein Satz zum Bereich)"
    if (triage.textAt("mode") in setOf("spec", "korrektur")) unknownHints(triage, data)
}

private fun CheckContext.triageAgainstAuftrag(
    triage: JsonNode,
    derivation: TriageDerivation,
) {
    if (derivation.question != null) {
        out += "triage.yaml: question fehlt, das Script `triage` verlangt eine Rückfrage: ${show(derivation.question)}"
        return
    }
    val ids = triage.texts("ids")
    if (triage.textAt("mode") != derivation.mode) {
        out += "triage.yaml: mode ist ${show(triage.textAt("mode"))}, das erste Wort des Auftrags ist ${show(derivation.mode)}"
    }
    if (ids.toSet() != derivation.ids.toSet()) {
        out += "triage.yaml: ids sind $ids, im Auftrag stehen ${derivation.ids} (Abhilfe: ids in triage.yaml wie im Auftrag eintragen)"
    }
    val missing = derivation.sourceHints - triage.texts("sourceHints").toSet()
    if (missing.isNotEmpty()) out += "triage.yaml: sourceHints enthalten nicht die im Auftrag genannten Quellen $missing"
    val keywords = triage.texts("keywords").size
    if (!derivation.hasText && keywords > 0) out += "triage.yaml: keywords müssen leer sein, der Auftrag nennt nur den Modus"
    if (derivation.hasText && keywords !in KEYWORDS) out += "triage.yaml: keywords sind $keywords, erwartet 3 bis 10"
}

/** Bei `spec` und `korrektur` muss jeder Dokumentname eine Quelle in `data/` treffen, sonst bleibt der Lauf leer. */
private fun CheckContext.unknownHints(
    triage: JsonNode,
    data: Catalog,
) {
    val known = data.sources.map { "${it.id} ${it.title}".lowercase() }
    triage.texts("sourceHints").filter { hint -> known.none { hint.lowercase() in it } }.forEach {
        out += "triage.yaml: sourceHint ${show(it)} trifft keine Quelle in data/ (Abhilfe: Begriff nach keywords, oder question setzen)"
    }
}

private val KEYWORDS = 3..10
