package de.tiregelwerk.sync.discover.pruefung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.discover.umsetzung.Catalog
import de.tiregelwerk.sync.gemeinsam.pruefung.CheckContext
import de.tiregelwerk.sync.gemeinsam.pruefung.UNPRINTABLE
import de.tiregelwerk.sync.gemeinsam.pruefung.auftrag
import de.tiregelwerk.sync.gemeinsam.pruefung.textAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.MODES
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import java.nio.file.Files

/** Ergebnis des `lueckenpruefer` (Schritt `discover`). */
internal const val SELECTION_REVIEW = "selection-review.yaml"

/** Höchstlänge eines Grunds laut Skill `spec-sync-luecken`. */
private const val MAX_GAP_REASON = 200

/** Prüft `auftrag.yaml` gegen `data/`; liegt schon eine Auswahl vor, auch diese ([auswahl]). */
internal fun CheckContext.discover() {
    auftrag()
    auswahl()
}

/**
 * Prüft `selection.yaml`, falls vorhanden. Den Auftrag hat `prepare` schon geprüft, er ändert sich im Lauf nicht mehr.
 * Ohne gültigen Modus gibt es nichts, wogegen sich die Auswahl prüfen ließe.
 */
internal fun CheckContext.auswahl() {
    val mode = read(RunFiles.AUFTRAG)?.textAt("mode")?.takeIf { it in MODES } ?: return
    if (Files.exists(dir.resolve("selection.yaml"))) selection(mode)
}

/**
 * Auswahl aus dem Katalog: jeder Treffer (`hit`) und jede Lücke des `lueckenpruefer` steht unter `selected` oder
 * `excluded`, je mit Grund. URLs aus der Auswahl werden nie wiederholt, nur bereinigte aus dem Katalog.
 * Im Modus `neu` mit Auswahl ist die Lückenprüfung Pflicht.
 */
internal fun CheckContext.selection(mode: String?) {
    val selected = entries("selection.yaml", "selected")
    val excluded = entries("selection.yaml", "excluded", optional = true)
    selected.forEachIndexed { i, s -> fields("selection.yaml: Eintrag ${i + 1}", s, "url", "reason") }
    excluded.forEachIndexed { i, s -> fields("selection.yaml: excluded ${i + 1}", s, "url", "reason") }
    val chosen = urls(selected)
    excluded.forEachIndexed { i, s ->
        if (s.textAt("url") != null && !s.urlOutside(chosen)) out += "selection.yaml: excluded ${i + 1} steht auch unter selected"
    }
    val covered = chosen + urls(excluded)
    val catalog = if (Files.exists(dir.resolve("catalog.yaml"))) entries("catalog.yaml", "entries") else null
    val listed = catalog?.let(::urls)
    excluded.forEachIndexed { i, s -> if (s.urlOutside(listed)) out += "selection.yaml: excluded ${i + 1}: URL nicht im Katalog" }
    catalog?.let { undecidedHits(it, covered) }
    when {
        Files.exists(dir.resolve(SELECTION_REVIEW)) -> gaps(covered, listed, catalog?.size)
        mode == "neu" && selected.isNotEmpty() -> out += "${SELECTION_REVIEW} fehlt: lueckenpruefer ist nicht gelaufen"
    }
}

private fun CheckContext.undecidedHits(
    catalog: List<JsonNode>,
    covered: Set<String>,
) = catalog
    .filter { it["hit"]?.asBoolean() == true && it.urlOutside(covered) }
    .mapNotNull { it.textAt("url")?.replace(UNPRINTABLE, " ") }
    .forEach { out += "selection.yaml: $it passt zum Auftrag, steht aber weder unter selected noch unter excluded" }

/** Jede Lücke aus `selection-review.yaml` stammt aus dem Katalog, hat einen kurzen Grund und ist entschieden. */
private fun CheckContext.gaps(
    covered: Set<String>,
    listed: Set<String>?,
    catalogSize: Int?,
) {
    checked(catalogSize)
    entries(SELECTION_REVIEW, "gaps").forEachIndexed { i, g ->
        val at = "${SELECTION_REVIEW}: Lücke ${i + 1}"
        fields(at, g, "url", "reason")
        if ((g.textAt("reason")?.length ?: 0) > MAX_GAP_REASON) out += "$at: reason länger als $MAX_GAP_REASON Zeichen"
        when {
            g.urlOutside(listed) -> out += "$at: URL nicht im Katalog"
            g.urlOutside(covered) -> out += "$at: steht weder unter selected noch unter excluded"
        }
    }
}

/** `checked` ist die Zahl der angesehenen Katalogeinträge; nennt der `lueckenpruefer` sie, muss sie dem Katalog entsprechen. */
private fun CheckContext.checked(catalogSize: Int?) {
    val checked = read(SELECTION_REVIEW)?.get("checked")?.takeUnless { it.isNull } ?: return
    when {
        !checked.isInt -> out += "$SELECTION_REVIEW: checked ist keine Zahl"
        catalogSize != null && checked.asInt() != catalogSize ->
            out += "$SELECTION_REVIEW: checked nennt ${checked.asInt()} Einträge, der Katalog hat $catalogSize"
    }
}

private fun urls(nodes: List<JsonNode>) = nodes.mapNotNull { it.textAt("url") }.map(Catalog::norm).toSet()

/** `true`, wenn es [set] gibt, die URL gesetzt ist und nicht darin steht. */
private fun JsonNode.urlOutside(set: Set<String>?) = set != null && textAt("url")?.let { Catalog.norm(it) !in set } == true
