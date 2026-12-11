package de.tiregelwerk.sync.review.pruefung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.pruefung.CheckContext
import de.tiregelwerk.sync.gemeinsam.pruefung.textAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import de.tiregelwerk.sync.review.umsetzung.ReviewFiles
import de.tiregelwerk.sync.review.umsetzung.ReviewFiles.ROWS
import de.tiregelwerk.sync.review.umsetzung.ReviewFiles.ROWS_BY_SIGHT
import de.tiregelwerk.sync.review.umsetzung.ReviewFiles.sightOf
import java.nio.file.Files

private val FINDING_ID = Regex("B-[0-9]{2,3}")
private val FINDING_ANSWER = Regex("befund (B-[0-9]{2,3})")
private val SEVERITIES = setOf("hoch", "mittel", "niedrig")
private val FIELDS = listOf("id", "sicht", "schwere", "ort", "regel", "befund", "fix")

/**
 * `check --step review`: gleicht die Antwort des `pruefer` (`review-answer.yaml`) mit `review-input.yaml` ab. Jeder
 * geänderte Eintrag hat alle 14 Zeilen, außer den vom Werkzeug entschiedenen (`maschinell`), mit `ok`, `nicht betroffen` oder `befund B-nn`; jeder Befund wird von einer
 * Zeile seiner Sicht genannt, hat einen Fix und einen Ort in `data/`.
 */
internal fun CheckContext.review() {
    val input = read(ReviewFiles.INPUT) ?: return
    val answer = read(ReviewFiles.ANSWER) ?: return
    val pr = input["pr"]
    if (pr == null || !pr.isInt || pr.asInt() < 1) out += "${ReviewFiles.INPUT}: pr fehlt oder ist keine Zahl"
    val art = input.textAt("art")
    if (art !in ReviewFiles.ARTS) out += "${ReviewFiles.INPUT}: art muss ${ReviewFiles.ARTS.joinToString(", ")} sein (ist: ${show(art)})"
    val files = input.list("changed").map { it.asText() }
    val machine = machine(input, files)
    val findings = findings(answer)
    checklist(answer, files, findings, machine)
}

/**
 * `maschinell` der Eingabe: je geänderter Datei die vom Werkzeug entschiedenen Zeilen 10 bis 12 mit ihren Befunden.
 * Diese Zeilen beantwortet der `pruefer` nicht.
 */
private fun CheckContext.machine(
    input: JsonNode,
    files: List<String>,
): Map<String, Map<Int, String>> {
    val list = input["maschinell"]
    if (list == null || !list.isArray) {
        out += "${ReviewFiles.INPUT}: Liste `maschinell` fehlt (agent-input erneut ausführen)"
        return emptyMap()
    }
    val decided = ReviewFiles.machineRows(input)
    val seen = mutableSetOf<String>()
    list.forEachIndexed { i, entry ->
        val file = entry.textAt("eintrag")
        val at = "${ReviewFiles.INPUT}: maschinell ${file?.let { show(it) } ?: (i + 1)}"
        if (file == null) {
            out += "$at: eintrag fehlt"
            return@forEachIndexed
        }
        if (file !in files) out += "$at: ist keine geänderte Datei"
        if (!seen.add(file)) out += "$at: doppelt"
        val rows = entry["antworten"]
        rows?.fieldNames()?.forEach { key ->
            val value = rows[key].textValue()
            if (key.toIntOrNull()?.let { it in ReviewFiles.MACHINE_ROWS } !=
                true
            ) {
                out += "$at: Zeile ${show(key)} entscheidet das Werkzeug nicht (10 bis 12)"
            }
            if (value !in
                ReviewFiles.MACHINE_VALUES
            ) {
                out += "$at: Zeile ${show(key)}: ${show(value)} ist weder ok, nicht betroffen noch befund"
            }
        }
        machineFindings(at, entry, decided[file].orEmpty())
    }
    (files - seen).forEach { out += "${ReviewFiles.INPUT}: maschinell ohne ${show(it)}" }
    return decided
}

/** Jede Zeile mit `befund` hat mindestens einen Befund, jeder Befund gehört zu einer solchen Zeile und hat Ort, Text und Fix. */
private fun CheckContext.machineFindings(
    at: String,
    entry: JsonNode,
    rows: Map<Int, String>,
) {
    val named = mutableSetOf<Int>()
    entry.list("befunde").forEach { f ->
        val row = f["zeile"]?.takeIf { it.isInt }?.asInt()
        if (row == null || rows[row] != "befund") {
            out += "$at: Befund ohne Zeile mit befund (zeile: ${show(f["zeile"]?.asText())})"
        } else {
            named += row
        }
        listOf("befund", "fix").filter { f.textAt(it) == null }.forEach { out += "$at: Befund $it fehlt oder ist kein Text" }
        f.textAt("ort")?.let { location("$at: Befund", it) } ?: run { out += "$at: Befund ort fehlt oder ist kein Text" }
    }
    rows
        .filterValues { it == "befund" }
        .keys
        .filter { it !in named }
        .forEach { out += "$at: Zeile $it ist befund, aber ohne Befund" }
}

private fun CheckContext.findings(answer: JsonNode): Map<String, JsonNode> {
    val result = linkedMapOf<String, JsonNode>()
    val list = answer["befunde"]
    if (list == null || !list.isArray) {
        out += "${ReviewFiles.ANSWER}: Liste `befunde` fehlt (leer ist erlaubt: [])"
        return result
    }
    list.forEachIndexed { i, f ->
        val id = f.textAt("id")
        val at = "${ReviewFiles.ANSWER}: Befund ${id?.let { show(it) } ?: (i + 1)}"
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
    val data = root.resolve("data").normalize()
    if (!path.startsWith("data/") || root.resolve(path).normalize().let { !it.startsWith(data) || it == data }) {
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
    machine: Map<String, Map<Int, String>>,
) {
    val list = answer["checkliste"]
    if (list == null || !list.isArray) {
        out += "${ReviewFiles.ANSWER}: Liste `checkliste` fehlt"
        return
    }
    val seen = mutableSetOf<String>()
    val mentioned = mutableSetOf<String>()
    list.forEachIndexed { i, entry ->
        val file = entry.textAt("eintrag")
        val at = "${ReviewFiles.ANSWER}: checkliste ${file?.let { show(it) } ?: (i + 1)}"
        if (file == null) {
            out += "$at: eintrag fehlt"
            return@forEachIndexed
        }
        if (file !in files) out += "$at: ist keine geänderte Datei aus ${ReviewFiles.INPUT}"
        if (!seen.add(file)) out += "$at: doppelt"
        rows(at, entry["antworten"], findings, mentioned, machine[file].orEmpty())
    }
    (files - seen).forEach { out += "${ReviewFiles.ANSWER}: checkliste ohne ${show(it)}" }
    (findings.keys - mentioned).forEach { out += "${ReviewFiles.ANSWER}: Befund $it wird von keiner Checklistenzeile genannt" }
}

private fun CheckContext.rows(
    at: String,
    answers: JsonNode?,
    findings: Map<String, JsonNode>,
    mentioned: MutableSet<String>,
    decided: Map<Int, String>,
) {
    if (answers == null || !answers.isObject) {
        out += "$at: antworten fehlt"
        return
    }
    val known = ROWS.map { it.toString() }.toSet()
    answers
        .fieldNames()
        .asSequence()
        .filter { it !in known }
        .forEach { out += "$at: Zeile ${show(it)} gibt es nicht (1 bis 14)" }
    for (row in ROWS) {
        val node = answers[row.toString()]
        if (row in decided) {
            if (node != null) out += "$at: Zeile $row entscheidet das Werkzeug (${ReviewFiles.INPUT}), nicht beantworten"
            continue
        }
        if (node == null) {
            out += "$at: Zeile $row fehlt"
            continue
        }
        val value = node.textValue()
        if (value == null) {
            out += "$at: Zeile $row ist kein Text (ok, nicht betroffen oder befund B-nn)"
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
