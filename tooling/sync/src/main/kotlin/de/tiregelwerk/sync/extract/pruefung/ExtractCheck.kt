package de.tiregelwerk.sync.extract.pruefung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.extract.umsetzung.Packages
import de.tiregelwerk.sync.gemeinsam.pruefung.CheckContext
import de.tiregelwerk.sync.gemeinsam.pruefung.textValue
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list

/** Abschnittsnummer wie in `toc.yaml` (`4.2.1`, `Anhang A.1`). */
private val SECTION = Regex("""\d+(?:\.\d+)*|Anhang [A-Z](?:\.\d+)*""")

/** Höchstlänge eines Grunds laut Skill `spec-sync-extract`. */
private const val MAX_REASON = 120

internal fun CheckContext.extract() {
    candidates().forEach { (id, c) -> lint("candidates.yaml: ${show(id)}", c.textValue("statement")) }
    coverage()
}

private fun CheckContext.coverage() {
    val coverage = read("coverage.yaml") ?: return
    val read = entries("coverage.yaml", "read")
    read.forEachIndexed { i, r -> fields("coverage.yaml: read ${i + 1}", r, "source", "section") }
    val distinct = read.map { it.textValue("source") to it.textValue("section") }.distinct().size
    if (distinct > Packages.MAX_SECTIONS) {
        out += "coverage.yaml: $distinct Abschnitte gelesen, höchstens ${Packages.MAX_SECTIONS} je Paket"
    }
    otherPackageReads(read)
    // `rejected` darf leer sein; ohne Grund meldet `coverage`.
    if (coverage.hasNonNull("rejected") && !coverage["rejected"].isArray) out += "coverage.yaml: rejected muss eine Liste sein"
    coverage.list("rejected").forEachIndexed { i, r -> fields("coverage.yaml: rejected ${i + 1}", r, "id") }
    if (coverage.hasNonNull("rejectedText") && !coverage["rejectedText"].isArray) {
        out += "coverage.yaml: rejectedText muss eine Liste sein"
    }
    coverage.list("rejectedText").forEachIndexed { i, r -> rejectedText("coverage.yaml: rejectedText ${i + 1}", r) }
}

/** Werte gehen in Haltepunkt-Notiz und PR-Text, darum Format und Länge prüfen und sie nie wiederholen. */
private fun CheckContext.rejectedText(
    at: String,
    r: JsonNode,
) {
    fields(at, r, "source", "section")
    if (r.textValue("source")?.let(RunFiles.SOURCE_ID::matches) == false) out += "$at: source ist keine gültige Quellen-ID"
    if (r.textValue("section")?.let(SECTION::matches) == false) out += "$at: section ist keine Abschnittsnummer"
    if ((r.textValue("reason")?.length ?: 0) > MAX_REASON) out += "$at: reason länger als $MAX_REASON Zeichen"
}

/** Gelesene Abschnitte, die laut `packages.yaml` zu einem anderen Paket gehören, bearbeitet ein Folgelauf. */
private fun CheckContext.otherPackageReads(read: List<JsonNode>) {
    val current = Packages.current(dir) ?: return
    val owner =
        Packages
            .packages(dir)
            .flatMap { p ->
                p.list("sections").map { (it.textValue("source") to it.textValue("section")) to p["number"]?.asInt() }
            }.toMap()
    read.forEachIndexed { i, r ->
        val other = owner[r.textValue("source") to r.textValue("section")]
        if (other != null && other != current) out += "coverage.yaml: read ${i + 1} gehört zu Paket $other, nicht zu Paket $current"
    }
}
