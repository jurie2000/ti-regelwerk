package de.tiregelwerk.sync.gemeinsam.pruefung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.model.Catalog
import de.tiregelwerk.sync.gemeinsam.umsetzung.Catalogs
import de.tiregelwerk.sync.gemeinsam.umsetzung.MODES
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.AUFTRAG
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.texts

private val KEYWORDS = 3..10

/** Bei `korrektur` wählen die Stichworte Anforderungen: kürzere Kürzel (`KT`, `TLS`) treffen fast jede. */
private const val MIN_KEYWORD_LENGTH = 4

/**
 * Prüft den fertigen Auftrag aus `klaeren` gegen `data/`: Modus, Listenfelder, Kennungen, Bereich, Stichworte und
 * Dokumentnamen. Alle Meldungen werden gesammelt. Fehlt die Datei, ist das ein Dateifehler.
 */
internal fun CheckContext.auftrag() {
    val auftrag = read(AUFTRAG) ?: return
    val mode = auftrag.textAt("mode")
    if (mode !in MODES) out += "$AUFTRAG: mode muss neu, spec oder korrektur sein (ist: ${show(mode)})"
    val lists = listOf("keywords", "sourceHints", "ids").filter { auftrag.hasNonNull(it) && !auftrag[it].isArray }
    lists.forEach { out += "$AUFTRAG: $it muss eine Liste sein" }
    if (auftrag.textAt("area") == null) out += "$AUFTRAG: area fehlt (ein Satz zum Bereich)"
    if (lists.isNotEmpty() || mode !in MODES) return
    val data = Catalogs.load(root)
    ids(auftrag, mode!!, data)
    keywords(auftrag, mode)
    hints(auftrag, mode, data)
}

private fun CheckContext.ids(
    auftrag: JsonNode,
    mode: String,
    data: Catalog,
) {
    val ids = auftrag.texts("ids")
    when {
        mode != "korrektur" && ids.isNotEmpty() ->
            out +=
                "$AUFTRAG: ids gibt es nur bei korrektur, der Modus ist $mode (Abhilfe: Quellen nach sourceHints)"
        mode == "korrektur" && ids.isEmpty() ->
            out +=
                "$AUFTRAG: korrektur braucht mindestens eine Kennung aus data/ (Fakt, Eintrag oder Quelle)"
    }
    val known = Catalogs.knownIds(data)
    ids.filter { it !in known }.forEach { out += "$AUFTRAG: Kennung ${show(it)} gibt es in data/ nicht (Schreibweise prüfen)" }
    val factSource = data.facts.associate { it.id to it.source }
    val sources = data.sources.map { it.id }.toSet()
    val expected = ids.mapNotNull { id -> factSource[id] ?: id.takeIf { it in sources } }
    val missing = expected - auftrag.texts("sourceHints").toSet()
    if (missing.isNotEmpty()) out += "$AUFTRAG: sourceHints enthalten nicht die Quellen der Kennungen: ${missing.distinct()}"
}

/** `spec` ohne Quelle prüft alle Quellen und braucht keine Stichworte; sonst sind drei bis zehn nötig. */
private fun CheckContext.keywords(
    auftrag: JsonNode,
    mode: String,
) {
    val keywords = auftrag.texts("keywords").size
    if (mode == "spec" && auftrag.texts("sourceHints").isEmpty()) {
        if (keywords > 0) out += "$AUFTRAG: keywords müssen leer sein, spec ohne Quelle prüft alle Quellen"
    } else if (keywords !in KEYWORDS) {
        out += "$AUFTRAG: keywords sind $keywords, erwartet 3 bis 10"
    }
    if (mode == "korrektur") {
        auftrag.texts("keywords").map { it.trim() }.filter { it.length < MIN_KEYWORD_LENGTH }.forEach {
            out +=
                "$AUFTRAG: keyword ${show(it)} hat weniger als $MIN_KEYWORD_LENGTH Zeichen und trifft bei korrektur fast jede " +
                "Anforderung (Abhilfe: ein spezifischeres Stichwort)"
        }
    }
}

/**
 * Bei `spec` und `korrektur` muss jeder Dokumentname eine Quelle in `data/` treffen, sonst bleibt der Lauf leer. Bei
 * `neu` darf keine Quelle schon in `data/` stehen, das wäre `spec`. Dokumentnamen für neue Quellen prüft erst `discover`.
 */
private fun CheckContext.hints(
    auftrag: JsonNode,
    mode: String,
    data: Catalog,
) {
    val hints = auftrag.texts("sourceHints")
    if (mode == "neu") {
        val sources = data.sources.associateBy { it.id.lowercase() }
        hints.mapNotNull { sources[it.lowercase()] }.forEach {
            out +=
                "$AUFTRAG: Die Quelle ${it.id} ist schon in data/ (Version ${it.version}). neu gilt für Quellen, die es noch nicht gibt. Meinst du spec?"
        }
        return
    }
    val known = data.sources.map { "${it.id} ${it.title}".lowercase() }
    hints.filter { hint -> known.none { hint.lowercase() in it } }.forEach {
        out += "$AUFTRAG: sourceHint ${show(it)} trifft keine Quelle in data/ (Abhilfe: Begriff nach keywords)"
    }
}
