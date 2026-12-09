package de.tiregelwerk.sync.triage.pruefung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.model.Catalog
import de.tiregelwerk.model.CatalogLoader
import de.tiregelwerk.sync.discover.pruefung.selection
import de.tiregelwerk.sync.gemeinsam.pruefung.CheckContext
import de.tiregelwerk.sync.gemeinsam.pruefung.textAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.MODES
import de.tiregelwerk.sync.triage.umsetzung.Triage
import de.tiregelwerk.sync.triage.umsetzung.TriageBase
import java.nio.file.Files

/**
 * Prüft `triage.yaml`; liegt schon eine Auswahl vor, auch diese (`SelectionCheck`). Mit [content] zusätzlich der Inhalt
 * gegen Auftrag und Quellen (`check --step triage`), die Aufrufe aus `scope` und `discover` prüfen nur den Aufbau.
 */
internal fun CheckContext.triage(content: Boolean = false) {
    val triage = read("triage.yaml") ?: return
    triageFields(triage)
    if (content && triage.textAt("question") == null) triageContent(triage)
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

/** Inhalt ohne gesetzte `question`: gegen den Auftrag (`state.json`) und die Quellen in `data/`. */
private fun CheckContext.triageContent(triage: JsonNode) {
    val data = if (Files.isDirectory(root.resolve("data"))) CatalogLoader.loadTree(root.resolve("data")) else null
    if (Files.exists(dir.resolve("state.json")) && data != null) {
        val base = Triage.derive(Triage.auftrag(dir), data)
        triageAgainstAuftrag(triage, base)
    }
    if (triage.textAt("area") == null) out += "triage.yaml: area fehlt (ein Satz zum Bereich)"
    if (data != null && triage.textAt("mode") in setOf("spec", "korrektur")) unknownHints(triage, data)
}

private fun CheckContext.triageAgainstAuftrag(
    triage: JsonNode,
    base: TriageBase,
) {
    if (base.question != null) {
        out += "triage.yaml: question fehlt, das Script `triage` verlangt eine Rückfrage: ${show(base.question)}"
        return
    }
    if (triage.textAt("mode") != base.mode) {
        out += "triage.yaml: mode ist ${show(triage.textAt("mode"))}, das erste Wort des Auftrags ist ${show(base.mode)}"
    }
    if (list(triage, "ids").toSet() != base.ids.toSet()) {
        out += "triage.yaml: ids sind ${list(triage, "ids")}, im Auftrag stehen ${base.ids} (Abhilfe: `triage` neu laufen lassen)"
    }
    val missing = base.sourceHints - list(triage, "sourceHints").toSet()
    if (missing.isNotEmpty()) out += "triage.yaml: sourceHints enthalten nicht die im Auftrag genannten Quellen $missing"
    val keywords = list(triage, "keywords").size
    if (!base.hasText && keywords > 0) out += "triage.yaml: keywords müssen leer sein, der Auftrag nennt nur den Modus"
    if (base.hasText && keywords !in KEYWORDS) out += "triage.yaml: keywords sind $keywords, erwartet 3 bis 10"
}

/** Bei `spec` und `korrektur` muss jeder Dokumentname eine Quelle in `data/` treffen, sonst bleibt der Lauf leer. */
private fun CheckContext.unknownHints(
    triage: JsonNode,
    data: Catalog,
) {
    val known = data.sources.map { "${it.id} ${it.title}".lowercase() }
    list(triage, "sourceHints").filter { hint -> known.none { hint.lowercase() in it } }.forEach {
        out += "triage.yaml: sourceHint ${show(it)} trifft keine Quelle in data/ (Abhilfe: Begriff nach keywords, oder question setzen)"
    }
}

private fun list(
    triage: JsonNode,
    key: String,
) = triage[key]?.mapNotNull { it.textValue()?.takeIf(String::isNotBlank) }.orEmpty()

private val KEYWORDS = 3..10
