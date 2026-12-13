package de.tiregelwerk.sync.sections.umsetzung

import com.fasterxml.jackson.databind.JsonNode

/**
 * Umfang eines `korrektur`-Auftrags auf Ebene der Anforderung: Gelesen wird ein ganzer Abschnitt, aufgenommen werden aber nur
 * Anforderungen, deren Block ein Stichwort aus `auftrag.yaml` enthält. Die übrigen gelten für `coverage` als „außerhalb des
 * Auftrags“: nicht offen, aber mit Zahl und IDs genannt, damit nichts still verloren geht. `agent-input` und `coverage` nutzen
 * dieselben Stichworte ([terms]) und dieselbe Aufteilung ([split]).
 *
 * Er gilt nur im Modus `korrektur`: `spec` und `neu` brauchen jede Anforderung (neue Version, ganze Quelle).
 */
object Anforderungsfilter {
    /** Anforderungen eines Abschnitts: [inScope] enthalten ein Stichwort, [outside] haben einen Block ohne Stichwort. */
    data class Split(
        val inScope: List<String>,
        val outside: List<String>,
    )

    /** Stichworte aus `auftrag.yaml`, getrimmt und klein geschrieben, ohne leere; leer, wenn `keywords` fehlt oder keine Liste ist. */
    fun terms(auftrag: JsonNode): List<String> =
        auftrag["keywords"]
            ?.takeIf { it.isArray }
            ?.map { it.asText().trim().lowercase() }
            .orEmpty()
            .filter { it.isNotEmpty() }

    /** Stichworte, wenn der Filter gilt; `null` in `neu` und `spec` und ohne Stichworte. */
    fun keywords(auftrag: JsonNode): List<String>? = if (auftrag["mode"]?.asText() == "korrektur") terms(auftrag).ifEmpty { null } else null

    /**
     * Teilt die Anforderungen in [sectionText] nach den Blöcken. Eine ID, die der Text nicht als Block trägt, steht in keiner
     * der beiden Listen; wer sie kennt (`requirements.yaml`), behandelt sie als offen.
     */
    fun split(
        sectionText: String,
        keywords: List<String>,
    ): Split {
        val (hit, miss) =
            Requirements
                .blocks(sectionText)
                .entries
                .partition { (_, block) -> block.lowercase().let { text -> keywords.any { it in text } } }
        return Split(hit.map { it.key }, miss.map { it.key })
    }

    /** IDs der Anforderungen in [sectionText], deren Block ein Stichwort aus [keywords] enthält, in Dokumentreihenfolge. */
    fun inScope(
        sectionText: String,
        keywords: List<String>,
    ): List<String> = split(sectionText, keywords).inScope
}
