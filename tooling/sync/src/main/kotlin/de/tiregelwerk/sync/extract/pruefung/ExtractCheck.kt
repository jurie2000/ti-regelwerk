package de.tiregelwerk.sync.extract.pruefung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.extract.umsetzung.PackageState
import de.tiregelwerk.sync.extract.umsetzung.Packages
import de.tiregelwerk.sync.gemeinsam.pruefung.CheckContext
import de.tiregelwerk.sync.gemeinsam.pruefung.textAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.verify.umsetzung.Locate

/** Abschnittsnummer wie in `toc.yaml` (`4.2.1`, `Anhang A.1`). */
private val SECTION = Regex("""\d+(?:\.\d+)*|Anhang [A-Z](?:\.\d+)*""")

/** Höchstlänge eines Grunds laut Skill `spec-sync-extract`. */
private const val MAX_REASON = 120

internal fun CheckContext.extract() {
    val used = if (PackageState.merged(dir)) emptySet() else PackageState.usedIds(dir)
    candidates().forEach { (id, c) ->
        lint("candidates.yaml: ${show(id)}", c.textAt("statement"))
        quote(id, c)
        if (id in
            used
        ) {
            out +=
                "candidates.yaml: ${show(
                    id,
                )} ist in einem abgeschlossenen Paket schon vergeben (erste freie ID ${PackageState.nextId(dir)})"
        }
    }
    coverage()
}

/** Das Prüfzitat muss im Text des Abschnitts stehen; fehlt der Text noch, prüft erst `locate`. */
private fun CheckContext.quote(
    id: String,
    c: JsonNode,
) {
    val source = c.textAt("source") ?: return
    val section = c.textAt("section") ?: return
    val quote = c.textAt("quote") ?: return
    if (Locate.quoteFound(dir, source, section, quote) == false) {
        out += "candidates.yaml: ${show(id)}: Zitat steht nicht im Text des Abschnitts"
    }
}

private fun CheckContext.coverage() {
    val coverage = read("coverage.yaml") ?: return
    val read = entries("coverage.yaml", "read")
    read.forEachIndexed { i, r -> fields("coverage.yaml: read ${i + 1}", r, "source", "section") }
    val distinct = read.map { it.textAt("source") to it.textAt("section") }.distinct().size
    val merged = PackageState.merged(dir)
    if (!merged && distinct > Packages.MAX_SECTIONS) {
        out += "coverage.yaml: $distinct Abschnitte gelesen, höchstens ${Packages.MAX_SECTIONS} je Paket"
    }
    if (!merged) otherPackageReads(read)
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
    if (r.textAt("source")?.let(RunFiles.SOURCE_ID::matches) == false) out += "$at: source ist keine gültige Quellen-ID"
    if (r.textAt("section")?.let(SECTION::matches) == false) out += "$at: section ist keine Abschnittsnummer"
    if ((r.textAt("reason")?.length ?: 0) > MAX_REASON) out += "$at: reason länger als $MAX_REASON Zeichen"
}

/** Gelesene Abschnitte, die laut `packages.yaml` zu einem anderen Paket gehören, bearbeitet ein Folgelauf. */
private fun CheckContext.otherPackageReads(read: List<JsonNode>) {
    val current = Packages.current(dir) ?: return
    val owner =
        Packages
            .packages(dir)
            .flatMap { p ->
                p.list("sections").map { (it.textAt("source") to it.textAt("section")) to p["number"]?.asInt() }
            }.toMap()
    read.forEachIndexed { i, r ->
        val other = owner[r.textAt("source") to r.textAt("section")]
        if (other != null && other != current) out += "coverage.yaml: read ${i + 1} gehört zu Paket $other, nicht zu Paket $current"
    }
}
