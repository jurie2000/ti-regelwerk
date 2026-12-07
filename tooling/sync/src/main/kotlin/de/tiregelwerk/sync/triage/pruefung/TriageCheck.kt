package de.tiregelwerk.sync.triage.pruefung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.discover.pruefung.selection
import de.tiregelwerk.sync.gemeinsam.pruefung.CheckContext
import de.tiregelwerk.sync.gemeinsam.pruefung.textAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.MODES
import java.nio.file.Files

/** Prüft `triage.yaml`; liegt schon eine Auswahl vor, auch diese (`SelectionCheck`). */
internal fun CheckContext.triage() {
    val triage = read("triage.yaml") ?: return
    triageFields(triage)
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
