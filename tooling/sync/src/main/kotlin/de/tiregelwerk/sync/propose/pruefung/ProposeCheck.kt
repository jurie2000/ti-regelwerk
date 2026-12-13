package de.tiregelwerk.sync.propose.pruefung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.pruefung.CheckContext
import de.tiregelwerk.sync.gemeinsam.pruefung.textAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.MODES
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.listAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import de.tiregelwerk.sync.propose.umsetzung.KeptCandidate
import de.tiregelwerk.sync.propose.umsetzung.KeptCandidates
import de.tiregelwerk.sync.verify.pruefung.LOCATOR_FIELDS
import java.io.IOException
import java.nio.file.Files

/** Feste `##`-Überschriften von `proposal.md` in dieser Reihenfolge (Skill `spec-sync-propose`). */
internal val HEADINGS =
    listOf("Quellen", "Fakten", "Modell-Einträge", "Geprüft, unverändert:", "Geklärt", "Folgelauf", "Offene Punkte")
private val OPEN_POINTS = listOf("Entscheidung", "Quelle fehlt", "Datenmodell")
private val FACT_NUMBER = Regex("F-([A-Z0-9]+)-(\\d+)")

/** Eine Zuordnung aus `fact-ids.yaml`. */
private class Assigned(
    val candidate: String,
    val id: String,
    val source: String,
    val change: String,
    val newId: String?,
)

/**
 * `check --step propose`: gleicht den Entwurf in `data/facts/` und `proposal.md` mit dem Lauf ab. Jeder belegte Kandidat
 * muss als Fakt mit der vergebenen ID, der übernommenen Aussage und dem `locator` aus `verified.yaml` dastehen oder in
 * `proposal.md` genannt sein (unter Folgelauf, Offene Punkte, Geprüft unverändert oder in einer Zeile mit „Weggelassen“; bei `abweichend` im Modus `spec` genügt sie nur, wenn die Quelle dieselbe Version hat). Schema, Reihenfolge und Textregeln prüft der Validator auf `data/`.
 */
internal fun CheckContext.propose() {
    val mode = read("auftrag.yaml")?.textAt("mode")
    if (mode !in MODES) {
        out += "auftrag.yaml: mode muss neu, spec oder korrektur sein (ist: ${show(mode)})"
        return
    }
    // Ohne lesbare Eingaben wäre jede weitere Meldung nur eine Folge davon.
    if (read("candidates.yaml") == null || read("verified.yaml") == null || read("fact-ids.yaml") == null) return
    val proposal = proposal()
    val assigned = assigned()
    val kept =
        try {
            KeptCandidates.read(dir, requireLocated = false).associateBy { it.id }
        } catch (e: IllegalArgumentException) {
            out += e.message.orEmpty()
            return
        }
    unassigned(assigned, kept.keys)
    val facts = mutableMapOf<String, Map<String, JsonNode>>()

    fun factsOf(source: String) = facts.getOrPut(source) { factsIn(source) }
    for (a in assigned) entry(mode!!, a, kept[a.candidate], ::factsOf, proposal?.let(::excuses).orEmpty())
    invented(assigned, ::factsOf)
    prefixes()
    if (proposal != null) headings(proposal)
}

private fun CheckContext.assigned(): List<Assigned> =
    entries("fact-ids.yaml", "ids").mapNotNull { n ->
        val at = "fact-ids.yaml: ${show(n.textAt("candidate"))}"
        fields(at, n, "candidate", "id", "source", "change")
        val source = n.textAt("source")
        if (source != null && !RunFiles.SOURCE_ID.matches(source)) {
            out += "$at: ungültige Quellen-ID ${show(source)}"
            return@mapNotNull null
        }
        Assigned(
            n.textAt("candidate") ?: return@mapNotNull null,
            n.textAt("id") ?: return@mapNotNull null,
            source ?: return@mapNotNull null,
            n.textAt("change") ?: return@mapNotNull null,
            n.textAt("newId"),
        )
    }

/** Jeder belegte Kandidat hat genau einen Eintrag in `fact-ids.yaml`, jede ID gehört einem Kandidaten. */
private fun CheckContext.unassigned(
    assigned: List<Assigned>,
    kept: Set<String>,
) {
    val candidates = assigned.map { it.candidate }
    (kept - candidates.toSet()).forEach { out += "fact-ids.yaml: $it ist belegt, hat aber keinen Eintrag (assign-ids erneut ausführen)" }
    candidates
        .groupingBy { it }
        .eachCount()
        .filterValues { it > 1 }
        .keys
        .forEach { out += "fact-ids.yaml: $it doppelt" }
    assigned
        .filter { it.change != "gleich" }
        .flatMap { listOfNotNull(it.id.takeIf { _ -> it.change == "neu" }, it.newId) }
        .groupingBy { it }
        .eachCount()
        .filterValues { it > 1 }
        .keys
        .forEach { out += "fact-ids.yaml: ID $it mehrfach vergeben" }
}

private fun CheckContext.entry(
    mode: String,
    a: Assigned,
    candidate: KeptCandidate?,
    factsOf: (String) -> Map<String, JsonNode>,
    proposal: String,
) {
    val at = "${show(a.candidate)} (${show(a.id)})"
    if (candidate == null) {
        out += "fact-ids.yaml: $at ist kein belegter Kandidat in candidates.yaml"
        return
    }
    if (a.source != candidate.source) {
        out += "fact-ids.yaml: $at: source ${show(a.source)} weicht von candidates.yaml ab (${show(candidate.source)})"
        return
    }
    val facts = factsOf(a.source)
    val mentioned = mentions(proposal, a.candidate) || mentions(proposal, a.id) || (a.newId != null && mentions(proposal, a.newId))
    when (a.change) {
        "gleich" -> {
            val fact = facts[a.id]
            if (fact == null) {
                out += "$at: Bestandsfakt ${a.id} fehlt in data/facts/${a.source}.yaml"
            } else if (KeptCandidates.norm(fact.str("statement")) != candidate.statement) {
                out += "$at: Bestandsfakt ${a.id} ist nicht mehr unverändert (change: gleich)"
            }
        }
        "neu" -> written(mode, at, a.id, candidate, facts, mentioned)
        "abweichend" ->
            when (mode) {
                // Gleiche Version wie im Bestand: die TI hat sich nicht geändert, `abweichend` ist ein Fehler bei uns (CLAUDE.md).
                "spec" if sameVersion(a.source) -> {
                    if (!mentioned) {
                        out +=
                            "$at: Quelle ${a.source} hat keine neue Version, abweichend ist kein spec: in proposal.md nennen (Folgelauf, korrektur)"
                    }
                    if ((a.newId != null && a.newId in facts) || facts[a.id].str("status") == "entfallen") {
                        out += "$at: Quelle ${a.source} hat keine neue Version, neuer Fakt und entfallen gehören nicht in diesen spec-Lauf"
                    }
                }

                "spec" -> {
                    val newId = a.newId
                    if (newId == null) {
                        out += "fact-ids.yaml: $at: newId fehlt bei abweichend"
                    } else {
                        written(mode, at, newId, candidate, facts, false)
                    }
                    val old = facts[a.id]
                    if (old == null) {
                        out += "$at: alter Fakt ${a.id} fehlt in data/facts/${a.source}.yaml"
                    } else if (old.str("status") != "entfallen") {
                        out += "$at: alter Fakt ${a.id} hat nicht den Status entfallen"
                    }
                }
                "korrektur" -> {
                    val fact = facts[a.id]
                    val same = fact != null && KeptCandidates.norm(fact.str("statement")) == candidate.statement
                    if (!same && !mentioned) out += "$at: Aussage von ${a.id} weder berichtigt noch in proposal.md genannt"
                    val type = fact?.get("lastChange").str("type")
                    if (same && type != mode) out += "$at: lastChange.type von ${a.id} ist ${show(type)}, der Lauf hat den Modus $mode"
                }
                // Modus neu: ein abweichender Bestandsfakt gehört nicht zum Auftrag, `assign-ids` hat ihn nur erkannt; nichts zu prüfen.
            }
        else -> out += "fact-ids.yaml: $at: change muss neu, gleich oder abweichend sein (ist: ${show(a.change)})"
    }
}

/** Der Fakt [id] muss dastehen (oder, mit [mayBeMissing], in `proposal.md` genannt sein) und zum Kandidaten passen. */
private fun CheckContext.written(
    mode: String,
    at: String,
    id: String,
    candidate: KeptCandidate,
    facts: Map<String, JsonNode>,
    mayBeMissing: Boolean,
) {
    val fact = facts[id]
    if (fact == null) {
        if (!mayBeMissing) out += "$at: Fakt $id fehlt in data/facts/${candidate.source}.yaml"
        return
    }
    if (KeptCandidates.norm(fact.str("statement")) !=
        candidate.statement
    ) {
        out += "$at: statement von $id weicht von der übernommenen Aussage ab"
    }
    val type = fact["lastChange"].str("type")
    if (type != mode) out += "$at: lastChange.type von $id ist ${show(type)}, der Lauf hat den Modus $mode"
    locator(at, id, fact, candidate.locator)
}

private fun CheckContext.locator(
    at: String,
    id: String,
    fact: JsonNode,
    expected: JsonNode?,
) {
    if (expected == null) return
    val given = fact["locator"]?.takeIf { it.isObject }
    val differing = LOCATOR_FIELDS.filter { given.str(it) != expected.str(it) }
    if (differing.isNotEmpty()) out += "$at: locator von $id weicht von verified.yaml ab (${differing.joinToString()})"
}

/** Neue Nummern, die `assign-ids` nicht vergeben hat: nur prüfbar, wenn es überhaupt neue gab. */
private fun CheckContext.invented(
    assigned: List<Assigned>,
    factsOf: (String) -> Map<String, JsonNode>,
) {
    for ((source, list) in assigned.groupBy { it.source }) {
        val ids = list.filter { it.change == "neu" }.map { it.id } + list.mapNotNull { it.newId }
        val prefix = read("fact-ids.yaml")?.get("prefixes").str(source)
        if (prefix == null || ids.isEmpty()) continue
        val max =
            ids
                .mapNotNull {
                    FACT_NUMBER
                        .matchEntire(it)
                        ?.groupValues
                        ?.get(2)
                        ?.toIntOrNull()
                }.maxOrNull() ?: continue
        factsOf(source).keys.forEach { id ->
            val m = FACT_NUMBER.matchEntire(id) ?: return@forEach
            if (m.groupValues[1] == prefix && (m.groupValues[2].toIntOrNull() ?: Int.MAX_VALUE) > max) {
                out += "data/facts/$source.yaml: $id steht nicht in fact-ids.yaml (ID nicht vergeben)"
            }
        }
    }
}

/** Jeder neu vorgeschlagene `factPrefix` steht in `data/sources/<id>.yaml`. */
private fun CheckContext.prefixes() {
    val proposed = read("fact-ids.yaml")?.get("proposedPrefixes") ?: return
    proposed.fields().forEach { (source, prefix) ->
        if (!RunFiles.SOURCE_ID.matches(source)) {
            out += "fact-ids.yaml: proposedPrefixes: ungültige Quellen-ID ${show(source)}"
            return@forEach
        }
        val file = root.resolve("data/sources/$source.yaml")
        val actual =
            try {
                if (Files.exists(file)) RunFiles.yaml.readTree(file.toFile()).str("factPrefix") else null
            } catch (e: IOException) {
                out += "data/sources/$source.yaml: ${show(e.message?.lineSequence()?.first())}"
                return@forEach
            }
        if (actual !=
            prefix.asText()
        ) {
            out += "data/sources/$source.yaml: factPrefix ist ${show(actual)}, vorgeschlagen ${show(prefix.asText())}"
        }
    }
}

private fun CheckContext.factsIn(source: String): Map<String, JsonNode> {
    val file = root.resolve("data/facts/$source.yaml")
    if (!Files.exists(file)) return emptyMap()
    return try {
        KeptCandidates.list(file, "facts").mapNotNull { f -> f.str("id")?.let { it to f } }.toMap()
    } catch (e: IOException) {
        out += "data/facts/$source.yaml: ${show(e.message?.lineSequence()?.first())}"
        emptyMap()
    } catch (e: IllegalArgumentException) {
        out += "data/facts/$source.yaml: ${show(e.message)}"
        emptyMap()
    }
}

private fun CheckContext.proposal(): String? {
    val file = dir.resolve("proposal.md")
    if (!Files.exists(file)) {
        out += "proposal.md fehlt"
        return null
    }
    return Files.readString(file)
}

/** Stellen von `proposal.md`, an denen ein weggelassener Fakt genannt werden darf; Fakten- und Belegtabellen zählen nicht. */
private fun excuses(text: String): String {
    val sections = split(unfenced(text), "## ").filter { it.first in setOf("Folgelauf", "Offene Punkte", "Geprüft, unverändert:") }
    return (sections.map { it.second } + unfenced(text).lines().filter { "Weggelassen" in it }).joinToString("\n")
}

/** Text ohne die Zeilen in Codeblöcken. */
private fun unfenced(text: String): String {
    var fenced = false
    return text
        .lines()
        .filter { line ->
            if (line.trimStart().startsWith("```")) fenced = !fenced
            !fenced && !line.trimStart().startsWith("```")
        }.joinToString("\n")
}

private fun mentions(
    text: String,
    id: String,
) = Regex("(?<![\\w-])${Regex.escape(id)}(?![\\w-])").containsMatchIn(text)

/** Genau die festen Überschriften in fester Reihenfolge, keine leeren Abschnitte (leer: „Keine.“). */
private fun CheckContext.headings(text: String) {
    val sections = split(text, "## ")
    if (sections.map { it.first } != HEADINGS) {
        out +=
            "proposal.md: Überschriften (##) müssen ${HEADINGS.joinToString(
                " · ",
            )} sein, sind: ${sections.joinToString(" · ") { show(it.first) }}"
        return
    }
    for ((name, body) in sections) {
        if (name != "Offene Punkte") {
            if (body.isBlank()) out += "proposal.md: Abschnitt $name ist leer (Keine. schreiben)"
            continue
        }
        val sub = split(body, "### ")
        if (sub.map { it.first } != OPEN_POINTS) {
            out +=
                "proposal.md: Offene Punkte braucht genau ${OPEN_POINTS.joinToString(
                    " · ",
                )} (###), hat: ${sub.joinToString(" · ") { show(it.first) }}"
        } else {
            sub.filter { it.second.isBlank() }.forEach { out += "proposal.md: Offene Punkte: ${it.first} ist leer (Keine. schreiben)" }
        }
    }
}

/** Abschnitte nach Überschriften der Ebene [marker]; Zeilen in Codeblöcken zählen nicht. Text vor der ersten Überschrift entfällt. */
private fun split(
    text: String,
    marker: String,
): List<Pair<String, String>> {
    val result = mutableListOf<Pair<String, StringBuilder>>()
    var fenced = false
    for (line in text.lines()) {
        if (line.trimStart().startsWith("```")) fenced = !fenced
        if (!fenced && line.startsWith(marker)) {
            result += line.removePrefix(marker).trim() to StringBuilder()
        } else {
            result.lastOrNull()?.second?.appendLine(line)
        }
    }
    return result.map { it.first to it.second.toString() }
}

/** Hat [source] laut `sources.yaml` dieselbe Version wie im Bestand? Ohne `sources.yaml` oder ohne den Eintrag: nein (wie bisher). */
private fun CheckContext.sameVersion(source: String): Boolean {
    if (!Files.exists(dir.resolve("sources.yaml"))) return false
    val entry = read("sources.yaml").listAt("sources")?.firstOrNull { it.textAt("id") == source } ?: return false

    fun version(key: String) = entry[key]?.asText()?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
    val old = version("oldVersion")
    return old != null && old == version("newVersion")
}
