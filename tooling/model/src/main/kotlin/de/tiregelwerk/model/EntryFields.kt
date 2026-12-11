package de.tiregelwerk.model

import com.fasterxml.jackson.databind.JsonNode

/**
 * Felder, die der Validator (am rohen YAML-Baum) und die Werkzeuge (am typisierten Modell) gleich lesen müssen. Ein Ort für die
 * Definition, `EntryFieldsTest` hält die beiden Sichten auf denselben Einträgen gleich. Das typisierte Modell kennt `steps` nur bei
 * einem [Flow]; der Baum liest `steps` an jedem Eintrag, denn nur Abläufe haben sie (`schema/flow.json`).
 * Nur `ProposeCheck` liest `lastChange.type` von Fakten (nicht von Modell-Einträgen) bewusst nullbar: fehlt es, ist das eine eigene Meldung.
 */
object EntryFields {
    /** Alle Fakten, die ein Eintrag nennt: sein `basedOn`, das der älteren Stände (`previous`) und das der Schritte eines Ablaufs. */
    fun basedOnIds(entry: ModelEntry): List<String> =
        entry.basedOn + entry.previous.flatMap { it.basedOn } + ((entry as? Flow)?.steps?.flatMap { it.basedOn }.orEmpty())

    /** Wie [basedOnIds] für einen Eintrag als YAML-Baum. */
    fun basedOnIds(node: JsonNode): List<String> =
        (
            node.path("basedOn").toList() + node.path("previous").flatMap { it.path("basedOn") } +
                node.path("steps").flatMap { it.path("basedOn") }
        ).map { it.asText() }

    /** `lastChange.type` eines Eintrags; leer, wenn es fehlt oder `null` ist. */
    fun lastChangeType(node: JsonNode): String =
        node
            .path("lastChange")
            .path("type")
            .takeUnless { it.isNull || it.isMissingNode }
            ?.asText()
            .orEmpty()
}
