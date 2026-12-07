package de.tiregelwerk.sync.verify.pruefung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.pruefung.CheckContext
import de.tiregelwerk.sync.gemeinsam.pruefung.textValue
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.Verdicts

private val CLASSES = setOf("beantwortet", "quelle_fehlt", "entscheidung")

internal fun CheckContext.verify(complete: Boolean) {
    // Ohne lesbare Eingaben wäre jede weitere Meldung nur eine Folge davon.
    if (read("candidates.yaml") == null || read("verified.yaml") == null) return
    val candidates = candidates()
    val judged = judgements(candidates)
    if (complete) unjudged(candidates.keys - judged)
}

/** Prüft jedes Urteil und liefert die beurteilten Kandidaten. */
private fun CheckContext.judgements(candidates: Map<String, JsonNode>): Set<String> {
    val judged = mutableSetOf<String>()
    for (v in entries("verified.yaml", "verified")) {
        val id = v.textValue("candidate")
        if (id == null) {
            out += "verified.yaml: Eintrag ohne candidate"
            continue
        }
        val at = "verified.yaml: ${show(id)}"
        if (!judged.add(id)) out += "$at doppelt"
        if (id !in candidates) out += "$at steht nicht in candidates.yaml"
        judgement(at, v, candidates[id])
    }
    return judged
}

private fun CheckContext.unjudged(open: Set<String>) {
    if (open.isEmpty()) return
    val missing = open - notLocated()
    if (missing.isNotEmpty()) out += "verified.yaml: ohne Urteil: ${missing.joinToString { show(it) }}"
}

private fun CheckContext.judgement(
    at: String,
    v: JsonNode,
    candidate: JsonNode?,
) {
    fields(at, v, "verdict", "reason")
    questions(at, v)
    val verdict = v.textValue("verdict") ?: return
    if (verdict !in Verdicts.ALL) out += "$at: unbekanntes verdict ${show(verdict)} (erlaubt: ${Verdicts.ALL.joinToString()})"
    if (verdict == "teilweise") fields(at, v, "suggestedStatement")
    if (verdict in Verdicts.KEPT) {
        lint(at, Verdicts.adoptedStatement(verdict, candidate?.textValue("statement"), v.textValue("suggestedStatement")))
    }
}

private fun CheckContext.questions(
    at: String,
    v: JsonNode,
) {
    if (v.hasNonNull("questions") && !v["questions"].isArray) out += "$at: questions muss eine Liste sein"
    v.list("questions").filter { it.textValue("class") !in CLASSES }.forEach {
        out += "$at: questions.class muss ${CLASSES.joinToString()} sein (ist: ${show(it.textValue("class"))})"
    }
}
