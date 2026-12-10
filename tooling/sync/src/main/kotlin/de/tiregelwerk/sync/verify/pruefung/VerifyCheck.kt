package de.tiregelwerk.sync.verify.pruefung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.pruefung.CheckContext
import de.tiregelwerk.sync.gemeinsam.pruefung.textAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import de.tiregelwerk.sync.gemeinsam.umsetzung.Verdicts
import java.nio.file.Files

private val LOCATOR_FIELDS = listOf("section", "page", "anchor", "requirement", "keyword", "link")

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
    val locators = locators()
    for (v in entries("verified.yaml", "verified")) {
        val id = v.textAt("candidate")
        if (id == null) {
            out += "verified.yaml: Eintrag ohne candidate"
            continue
        }
        val at = "verified.yaml: ${show(id)}"
        if (!judged.add(id)) out += "$at doppelt"
        if (id !in candidates) out += "$at steht nicht in candidates.yaml"
        judgement(at, v, candidates[id], locators[id])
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
    located: JsonNode?,
) {
    fields(at, v, "verdict", "reason")
    locator(at, v, located)
    counterChecks(at, v)
    questions(at, v)
    followUp(at, v)
    val verdict = v.textAt("verdict") ?: return
    if (verdict !in Verdicts.ALL) out += "$at: unbekanntes verdict ${show(verdict)} (erlaubt: ${Verdicts.ALL.joinToString()})"
    if (verdict == "teilweise") fields(at, v, "suggestedStatement")
    if (verdict in Verdicts.KEPT) {
        lint(at, Verdicts.adoptedStatement(verdict, candidate?.textAt("statement"), v.textAt("suggestedStatement")))
    }
}

/** Der `locator` im Urteil muss der aus `located.yaml` sein; `propose` und der Bericht nehmen ihn vor dem aus `locate`. */
private fun CheckContext.locator(
    at: String,
    v: JsonNode,
    located: JsonNode?,
) {
    val given = v["locator"]?.takeIf { it.isObject } ?: return
    if (located == null) return
    val differing = LOCATOR_FIELDS.filter { given.str(it) != located.str(it) }
    if (differing.isNotEmpty()) out += "$at: locator weicht von located.yaml ab (${differing.joinToString()})"
}

private fun CheckContext.counterChecks(
    at: String,
    v: JsonNode,
) {
    if (v.hasNonNull("counterChecks") && !v["counterChecks"].isArray) out += "$at: counterChecks muss eine Liste sein"
    v.list("counterChecks").forEach {
        fields("$at: counterChecks", it, "where", "finding")
        if (it.str("effect") !in Verdicts.EFFECTS) {
            out += "$at: counterChecks.effect muss ${Verdicts.EFFECTS.joinToString()} sein (ist: ${show(it.str("effect"))})"
        }
    }
}

private fun CheckContext.questions(
    at: String,
    v: JsonNode,
) {
    if (v.hasNonNull("questions") && !v["questions"].isArray) out += "$at: questions muss eine Liste sein"
    v.list("questions").forEach { q ->
        fields("$at: questions", q, "q")
        val kind = q.textAt("class")
        if (kind !in Verdicts.CLASSES) {
            out += "$at: questions.class muss ${Verdicts.CLASSES.joinToString()} sein (ist: ${show(kind)})"
        }
        if (kind == "beantwortet" || kind == "quelle_fehlt") fields("$at: questions ($kind)", q, "answer")
        val blocking = q.str("blocking")
        when {
            kind == "entscheidung" && blocking !in Verdicts.BLOCKING ->
                out += "$at: questions.blocking muss ${Verdicts.BLOCKING.joinToString()} sein (ist: ${show(blocking)})"
            kind != "entscheidung" && blocking != null -> out += "$at: questions.blocking gibt es nur bei entscheidung"
        }
    }
}

private fun CheckContext.followUp(
    at: String,
    v: JsonNode,
) {
    if (v.hasNonNull("followUp") && !v["followUp"].isArray) out += "$at: followUp muss eine Liste sein"
    v.list("followUp").forEach {
        fields("$at: followUp", it, "source", "section", "quote", "statement")
        lint("$at: followUp", it.textAt("statement"))
    }
}

private fun CheckContext.located(): List<JsonNode> =
    if (Files.exists(dir.resolve("located.yaml"))) entries("located.yaml", "results") else emptyList()

private fun CheckContext.notLocated(): Set<String> =
    located().filter { it.textAt("status") == "nicht_auffindbar" }.mapNotNull { it.textAt("candidate") }.toSet()

private fun CheckContext.locators(): Map<String, JsonNode> {
    val result = mutableMapOf<String, JsonNode>()
    for (r in located()) {
        val id = r.textAt("candidate") ?: continue
        r["locator"]?.takeIf { it.isObject }?.let { result[id] = it }
    }
    return result
}
