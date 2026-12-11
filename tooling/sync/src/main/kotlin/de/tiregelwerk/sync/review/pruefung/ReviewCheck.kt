package de.tiregelwerk.sync.review.pruefung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.pruefung.CheckContext
import de.tiregelwerk.sync.gemeinsam.pruefung.textAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import java.nio.file.Files

/** Dateien des Schritts `review` unter `runs/<id>/`. */
internal const val REVIEW_INPUT = "review-input.yaml"
internal const val REVIEW_ANSWER = "review-answer.yaml"

/** Sichten des `pruefer` und die Checklistenzeilen, die zu ihnen gehören (`.claude/agents/pruefer.md`). */
internal val ROWS_BY_SIGHT =
    linkedMapOf(
        "belege" to 1..3,
        "einheitlichkeit" to 4..7,
        "vollstaendigkeit" to 8..9,
        "aenderungsart" to 10..12,
        "llm" to 13..14,
    )

internal val ROWS = ROWS_BY_SIGHT.values.flatMap { it }
private val FINDING_ID = Regex("B-[0-9]{2,3}")
private val FINDING_ANSWER = Regex("befund (B-[0-9]{2,3})")
private val SEVERITIES = setOf("hoch", "mittel", "niedrig")
private val FIELDS = listOf("id", "sicht", "schwere", "ort", "regel", "befund", "fix")

internal fun sightOf(row: Int) = ROWS_BY_SIGHT.entries.first { row in it.value }.key

/**
 * `check --step review`: gleicht die Antwort des `pruefer` (`review-answer.yaml`) mit `review-input.yaml` ab. Jeder
 * geänderte Eintrag hat alle 14 Zeilen mit `ok`, `nicht betroffen` oder `befund B-nn`; jeder Befund wird von einer
 * Zeile seiner Sicht genannt, hat einen Fix und einen Ort in `data/`.
 */
internal fun CheckContext.review() {
    val input = read(REVIEW_INPUT) ?: return
    val answer = read(REVIEW_ANSWER) ?: return
    val files = input.list("changed").map { it.asText() }
    val findings = findings(answer)
    checklist(answer, files, findings)
}

private fun CheckContext.findings(answer: JsonNode): Map<String, JsonNode> {
    val result = linkedMapOf<String, JsonNode>()
    val list = answer["befunde"]
    if (list == null || !list.isArray) {
        out += "$REVIEW_ANSWER: Liste `befunde` fehlt (leer ist erlaubt: [])"
        return result
    }
    list.forEachIndexed { i, f ->
        val id = f.textAt("id")
        val at = "$REVIEW_ANSWER: Befund ${id?.let { show(it) } ?: (i + 1)}"
        FIELDS.filter { f.textAt(it) == null }.forEach { out += "$at: $it fehlt oder ist kein Text" }
        if (id != null && !FINDING_ID.matches(id)) out += "$at: id entspricht nicht B-[0-9]{2,3}"
        val sight = f.textAt("sicht")
        if (sight != null && sight !in ROWS_BY_SIGHT) out += "$at: sicht ${show(sight)} ist keine Sicht des pruefer"
        val severity = f.textAt("schwere")
        if (severity != null && severity !in SEVERITIES) out += "$at: schwere muss hoch, mittel oder niedrig sein"
        if (f.str("status") != "offen") out += "$at: status muss offen sein"
        if (f["nachweis"] != null && !f["nachweis"].isNull) out += "$at: nachweis muss null sein"
        f.textAt("ort")?.let { location(at, it) }
        if (id != null && result.put(id, f) != null) out += "$at: doppelt"
    }
    return result
}

/** `ort` nennt eine vorhandene Datei in `data/`, danach optional `:<Feld>`; nie Zeilennummern. */
private fun CheckContext.location(
    at: String,
    ort: String,
) {
    val path = ort.substringBefore(':')
    if (!path.startsWith("data/") || ".." in path.split('/')) {
        out += "$at: ort muss mit einer Datei unter data/ beginnen (ist: ${show(ort)})"
    } else if (!Files.isRegularFile(root.resolve(path))) {
        out += "$at: ort ${show(path)} gibt es nicht"
    }
    if (Regex(":[0-9]+$").containsMatchIn(ort)) out += "$at: ort nennt eine Zeilennummer, stattdessen das Feld oder die ID"
}

private fun CheckContext.checklist(
    answer: JsonNode,
    files: List<String>,
    findings: Map<String, JsonNode>,
) {
    val list = answer["checkliste"]
    if (list == null || !list.isArray) {
        out += "$REVIEW_ANSWER: Liste `checkliste` fehlt"
        return
    }
    val seen = mutableSetOf<String>()
    val mentioned = mutableSetOf<String>()
    list.forEachIndexed { i, entry ->
        val file = entry.textAt("eintrag")
        val at = "$REVIEW_ANSWER: checkliste ${file?.let { show(it) } ?: (i + 1)}"
        if (file == null) {
            out += "$at: eintrag fehlt"
            return@forEachIndexed
        }
        if (file !in files) out += "$at: ist keine geänderte Datei aus $REVIEW_INPUT"
        if (!seen.add(file)) out += "$at: doppelt"
        rows(at, entry["antworten"], findings, mentioned)
    }
    (files - seen).forEach { out += "$REVIEW_ANSWER: checkliste ohne ${show(it)}" }
    (findings.keys - mentioned).forEach { out += "$REVIEW_ANSWER: Befund $it wird von keiner Checklistenzeile genannt" }
}

private fun CheckContext.rows(
    at: String,
    answers: JsonNode?,
    findings: Map<String, JsonNode>,
    mentioned: MutableSet<String>,
) {
    if (answers == null || !answers.isObject) {
        out += "$at: antworten fehlt"
        return
    }
    val keys = answers.fieldNames().asSequence().toList()
    (keys.filter { it.toIntOrNull() !in ROWS }).forEach { out += "$at: Zeile ${show(it)} gibt es nicht (1 bis 14)" }
    for (row in ROWS) {
        val value = answers[row.toString()]?.asText()
        if (value == null) {
            out += "$at: Zeile $row fehlt"
            continue
        }
        val id = FINDING_ANSWER.matchEntire(value)?.groupValues?.get(1)
        when {
            value == "ok" || value == "nicht betroffen" -> Unit
            id == null -> out += "$at: Zeile $row: ${show(value)} ist weder ok, nicht betroffen noch befund B-nn"
            id !in findings -> out += "$at: Zeile $row nennt $id, der Befund fehlt in `befunde`"
            findings.getValue(id).textAt("sicht") != sightOf(row) ->
                out += "$at: Zeile $row nennt $id, dessen sicht ist nicht ${sightOf(row)}"
            else -> mentioned += id
        }
    }
}
