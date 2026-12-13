package de.tiregelwerk.sync.sections.umsetzung

import com.fasterxml.jackson.databind.JsonNode

/**
 * Umfang eines `korrektur`-Auftrags auf Ebene der Anforderung: Gelesen wird ein ganzer Abschnitt, aufgenommen werden aber nur
 * Anforderungen, deren Block ein Stichwort aus `auftrag.yaml` enthält. Die übrigen gelten für `coverage` als „außerhalb des
 * Auftrags“: nicht offen, aber mit Zahl und IDs genannt, damit nichts still verloren geht. `agent-input` und `coverage` nutzen
 * dieselbe Rechnung.
 *
 * Er gilt nur im Modus `korrektur`: `spec` und `neu` brauchen jede Anforderung (neue Version, ganze Quelle).
 */
object Anforderungsfilter {
    /** Stichworte (klein geschrieben), wenn der Filter gilt; `null` in `neu` und `spec` und ohne Stichworte. */
    fun keywords(auftrag: JsonNode): List<String>? {
        if (auftrag["mode"]?.asText() != "korrektur") return null
        val list = auftrag["keywords"]?.takeIf { it.isArray }?.map { it.asText().lowercase() }.orEmpty()
        return list.filter { it.isNotBlank() }.ifEmpty { null }
    }

    /** IDs der Anforderungen in [sectionText], deren Block ein Stichwort aus [keywords] enthält, in Dokumentreihenfolge. */
    fun inScope(
        sectionText: String,
        keywords: List<String>,
    ): List<String> =
        Requirements
            .blocks(sectionText)
            .filter { (_, block) -> block.lowercase().let { text -> keywords.any { it in text } } }
            .keys
            .toList()
}
