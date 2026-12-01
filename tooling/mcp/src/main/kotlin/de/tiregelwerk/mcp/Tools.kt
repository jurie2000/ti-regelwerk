package de.tiregelwerk.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDate

/** Die sechs Tools als reine Funktionen über eine [Source]; jede Antwort ist kompakter Text (Abschnitt 8). */
class Tools(
    private val src: Source,
    private val today: LocalDate = LocalDate.now(),
) {
    private val boundary get() = src.date.minusMonths(src.archiveAfterMonths.toLong()).toString()

    private fun day(at: String?): String = at?.also { LocalDate.parse(it) } ?: today.toString()

    private fun old(at: String) = at < boundary

    /** Eintrag zum Datum [at]: erst `ti.sqlite` (aktuell + previous), nur bei altem [at] zusätzlich das Archiv. */
    private fun lookup(
        id: String,
        at: String,
    ): Entry? {
        src.main().entryAt(id, at)?.let { return it }
        if (!old(at)) return null
        val arc = src.archive() ?: return null
        return arc.entryAt(id, at, arc.find(id) ?: src.main().find(id))
    }

    /** IDs aus [sql] in `ti.sqlite` und (nur bei altem [at]) im Archiv. */
    private fun ids(
        at: String,
        sql: String,
        vararg args: Any?,
    ): List<String> {
        val all = src.main().rows(sql, *args) + if (old(at)) src.archive()?.rows(sql, *args).orEmpty() else emptyList()
        return all.map { it.values.first()!! }.distinct()
    }

    private fun finish(
        lines: List<String>,
        at: String?,
        page: Int = 1,
        pageable: Boolean = false,
        hint: String = "gezielter fragen, z. B. include weglassen",
    ): String {
        val chunks = mutableListOf(mutableListOf<String>())
        var size = 0
        for (l in lines) {
            if (size + l.length > MAX_CHARS && chunks.last().isNotEmpty()) {
                chunks += mutableListOf<String>()
                size = 0
            }
            chunks.last() += l.take(MAX_CHARS)
            size += l.length + 1
        }
        val p = page.coerceAtLeast(1)
        val body = chunks.getOrElse(p - 1) { mutableListOf("Seite $p existiert nicht (${chunks.size} Seiten).") }
        val more =
            when {
                p < chunks.size && pageable -> "… gekürzt, weiter mit page=${p + 1} (Seite $p von ${chunks.size})"
                p < chunks.size -> "… gekürzt (Seite $p von ${chunks.size}); $hint"
                else -> null
            }
        return (body + listOfNotNull(more, at?.let { "Stichtag $it" }, "Daten v${src.version} · Stand ${src.date}")).joinToString("\n")
    }

    /** Zeilen der Seite [page] von [items] plus Hinweiszeile „… N weitere“, wenn noch Seiten folgen. */
    private fun <T> pageOf(
        items: List<T>,
        limit: Int,
        page: Int,
        render: (T) -> String,
    ): List<String> {
        val size = limit.coerceIn(1, MAX_PAGE_SIZE)
        val no = page.coerceAtLeast(1)
        val skip = ((no - 1).toLong() * size).coerceAtMost(items.size.toLong()).toInt()
        val shown = items.drop(skip).take(size)
        val rest = items.size - skip - shown.size
        return shown.map(render) + if (rest > 0) listOf("… $rest weitere, weiter mit page=${no + 1}") else emptyList()
    }

    private fun Entry.header(): String =
        listOfNotNull(
            id,
            name.takeIf { cls in setOf("component", "flow", "source") },
            kind.takeIf { cls != "flow" },
            row["status"],
            from?.let { "gilt seit $it" } ?: row["version"]?.let { "v$it" },
        ).joinToString(" · ")

    private fun notFound(
        id: String,
        at: String,
    ) = if (src.main().find(id) == null &&
        (!old(at) || src.archive()?.find(id) == null)
    ) {
        "Nicht gefunden: $id"
    } else {
        "$id gilt am $at nicht."
    }

    fun search(
        query: String,
        kind: String? = null,
        at: String? = null,
        limit: Int = SEARCH_LIMIT,
        page: Int = 1,
    ): String {
        val d = day(at)
        val fts =
            query
                .split(Regex("\\s+"))
                .map { it.replace("\"", "") }
                .filter { it.isNotEmpty() }
                .let { t ->
                    t.mapIndexed { i, w ->
                        "\"$w\"" +
                            if (i == t.lastIndex) "*" else ""
                    }
                }.joinToString(" ")
        if (fts.isEmpty()) return finish(listOf("Leere Suchanfrage."), null)
        val sql = "SELECT id FROM search WHERE search MATCH ? ORDER BY rank LIMIT 500"
        val hits =
            ids(d, sql, fts)
                .mapNotNull { lookup(it, d) }
                .filter { kind == null || kind == it.cls || kind == it.kind }
        val lines =
            pageOf(hits, limit, page) {
                "${it.id} · ${it.kind} · ${it.name}" +
                    (it.summary?.takeIf { s -> s != it.name }?.let { s -> " — $s" } ?: "")
            }
        return finish(lines.ifEmpty { listOf("Keine Treffer.") }, at, hint = "kleineres limit wählen")
    }

    private fun Entry.sourceLine() = "$id · $name · v${row["version"]} · Stand ${row["retrieved"]}"

    /** Alle erfassten Quellen mit Version und Abrufdatum; mit [at] nur die zum Stichtag bereits abgerufenen. */
    fun sources(
        at: String? = null,
        limit: Int = SOURCES_LIMIT,
        page: Int = 1,
    ): String {
        val d = day(at)
        // Filter und Sortierung in SQL: geladen werden nur die Quellen der Seite, nicht alle.
        val all = ids(d, "SELECT id FROM sources WHERE retrieved <= ? ORDER BY id", d).sorted()
        val lines = pageOf(all, limit, page) { id -> lookup(id, d)?.sourceLine() ?: id }
        val empty = if (all.isEmpty()) "Keine Quellen erfasst." else "Seite ${page.coerceAtLeast(1)} existiert nicht."
        return finish(lines.ifEmpty { listOf(empty) }, at, hint = "kleineres limit wählen")
    }

    fun get(
        id: String,
        at: String? = null,
        include: List<String> = emptyList(),
    ): String {
        val d = day(at)
        val e = lookup(id, d) ?: return finish(listOf(notFound(id, d)), at)
        val lines = mutableListOf(e.header())
        val text = e.row["statement"] ?: e.summary
        text?.let { lines += it }
        if ("description" in include) e.row["description"]?.let { lines += it }
        e.row["a"]?.let { lines += "Verbindet: $it ↔ ${e.row["b"]}" + (e.row["protocol"]?.let { p -> " ($p)" } ?: "") }
        if (e.cls ==
            "component"
        ) {
            connections(id, d).takeIf { it.isNotEmpty() }?.let {
                lines +=
                    "Verbindungen: " + it.joinToString(", ") { c -> c.first }
            }
        }
        list(e.row["subjects"]).takeIf { it.isNotEmpty() }?.let { lines += "Betrifft: ${it.joinToString(", ")}" }
        e.row["source"]?.let { lines += "Quelle: $it ${e.row["section"].orEmpty()}".trim() }
        if (e.cls == "flow") lines += "Schritte: get_flow $id"
        e.row["deadlines"]?.let {
            lines +=
                "Fristen: " + Json.parseToJsonElement(it).jsonArray.joinToString("; ") { f -> deadline(f.jsonObject) }
        }
        if (e.basedOn.isNotEmpty()) lines += "Belege: ${e.basedOn.joinToString(", ")}"
        if ("facts" in include || "sources" in include) lines += evidence(e, "sources" in include, d)
        if ("history" in include) lines += history(e)
        return finish(lines, at)
    }

    /** Fristen stehen in der DB mit Datum als Text oder (Jackson-Standard) als [Jahr, Monat, Tag]. */
    private fun deadline(f: JsonObject): String {
        val d = f["date"]
        val date =
            if (d is JsonArray) {
                d.joinToString(
                    "-",
                ) { "%02d".format(it.jsonPrimitive.content.toInt()) }
            } else {
                d?.jsonPrimitive?.content
            }
        return "$date ${f["what"]?.jsonPrimitive?.content}"
    }

    /** Fundstelle eines Fakts: Anforderung (Schlüsselwort), Seite, Anker und Link, soweit vorhanden. */
    private fun place(json: String): String? {
        val l = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null

        fun v(k: String) = l[k]?.jsonPrimitive?.content?.takeIf { it != "null" }
        val req = v("requirement")?.let { it + (v("keyword")?.let { k -> " ($k)" } ?: "") }
        return listOfNotNull(
            req,
            v("page")?.let { "S. $it" },
            v("anchor")?.let { "Anker $it" },
            v("link"),
        ).joinToString(", ").ifEmpty { null }
    }

    private fun evidence(
        e: Entry,
        withSources: Boolean,
        at: String,
    ): List<String> =
        e.basedOn.flatMap { f ->
            // Fakten und Quellen liegen nur im Archiv, wenn kein Eintrag in data/ mehr auf sie verweist.
            fun raw(x: String) = src.main().find(x)?.second ?: if (old(at)) src.archive()?.find(x)?.second else null
            val fact = raw(f)
            val s = fact?.get("source")?.let(::raw)
            listOfNotNull(
                "$f: ${fact?.get("statement") ?: "unbekannt"} (${fact?.get("source")} ${fact?.get("section").orEmpty()})".trim(),
                fact?.get("locator")?.let(::place)?.let { "  Fundstelle: $it" },
                s?.takeIf { withSources }?.let { "  Quelle ${it["id"]}: ${it["title"]} v${it["version"]}, ${it["url"]}" },
            )
        }

    private fun history(e: Entry): List<String> =
        listOfNotNull(
            e.row["revision"]?.let {
                "Letzte Änderung: Revision $it, ${e.row["change_type"]} ${e.row["change_date"]}" +
                    (e.row["change_note"]?.let { n -> ": $n" } ?: "")
            },
        ) +
            e.states.map { "Früherer Stand ${it["valid_from"]} bis ${it["valid_until"]}: ${it["summary"] ?: e.summary} (${it["status"]})" }

    /** Verbindungen von [id] zum Datum [at] als (Anzeige, Verbindung). */
    private fun connections(
        id: String,
        at: String,
    ): List<Pair<String, Entry>> =
        ids(at, "SELECT id FROM connections WHERE a = ? OR b = ? ORDER BY id", id, id).mapNotNull { lookup(it, at) }.map { c ->
            val other = if (c.row["a"] == id) c.row["b"] else c.row["a"]
            "$other (${c.id}${c.row["protocol"]?.let { p -> ", $p" } ?: ""})" to c
        }

    fun getFlow(
        id: String,
        at: String? = null,
    ): String {
        val d = day(at)
        val f = lookup(id, d)
        if (f?.cls != "flow") return finish(listOf(if (f == null) notFound(id, d) else "$id ist kein Ablauf (${f.cls})."), at)
        val db = if (src.main().find(id) != null) src.main() else src.archive() ?: src.main()

        fun label(c: String?) = c?.let { x -> lookup(x, d)?.let { "${it.name} ($x)" } ?: x }
        val steps =
            db.rows("SELECT * FROM flow_steps WHERE flow_id = ? ORDER BY n", id).map {
                "${it["n"]}. ${label(it["from_id"])} → ${label(it["to_id"])}" + (it["via"]?.let { v -> " via $v" } ?: "") +
                    (it["message"]?.let { m -> ": $m" } ?: "")
            }
        val lines =
            listOf(f.header(), f.summary.orEmpty()) + steps +
                (f.basedOn.takeIf { it.isNotEmpty() }?.let { listOf("Belege: ${it.joinToString(", ")}") } ?: emptyList())
        return finish(lines.filter { it.isNotEmpty() }, at)
    }

    fun neighbors(
        id: String,
        at: String? = null,
        page: Int = 1,
    ): String {
        val d = day(at)
        val c = lookup(id, d)
        if (c?.cls != "component") return finish(listOf(if (c == null) notFound(id, d) else "$id ist keine Komponente (${c.cls})."), at)
        val conns = connections(id, d).map { (label, e) -> "Verbindung: $label — ${e.summary}" }
        val rules =
            ids(
                d,
                "SELECT id FROM rules WHERE EXISTS (SELECT 1 FROM json_each(subjects) WHERE value = ?) ORDER BY id",
                id,
            ).mapNotNull {
                lookup(it, d)
            }.map { "Regel: ${it.id} (${it.kind}) — ${it.summary}" }
        return finish(listOf(c.header()) + (conns + rules).ifEmpty { listOf("Keine Verbindungen oder Regeln.") }, at, page, pageable = true)
    }

    fun changesSince(
        version: String,
        page: Int = 1,
    ): String {
        val newer = src.versions().filter { cmp(it, version) > 0 }.sortedWith(::cmp)
        val lines =
            newer.flatMap { v ->
                val ch =
                    src.changes(v)?.let {
                        (Json.parseToJsonElement(it).jsonObject["changes"] as? JsonArray).orEmpty().map { c ->
                            c.jsonObject
                        }
                    }
                listOf("v$v:") + (ch?.let { groups(it) } ?: listOf("  (changes.json nicht verfügbar)"))
            }
        return finish(lines.ifEmpty { listOf("Keine neueren Versionen als v$version.") }, null, page, pageable = true)
    }

    private fun groups(ch: List<JsonObject>): List<String> =
        listOf("neu", "spec", "korrektur", "entfallen", "archiviert").flatMap { kind ->
            ch.filter { it["change"]?.jsonPrimitive?.content == kind }.map { c ->
                fun s(k: String) = c[k]?.jsonPrimitive?.content
                "  $kind: ${s("id")} · ${s("kind")} · Rev ${s("revision")}" + (s("note")?.let { n -> " — $n" } ?: "")
            }
        }

    companion object {
        /** Näherung für ~2.000 Tokens je Antwort. */
        const val MAX_CHARS = 8000

        const val SEARCH_LIMIT = 10
        const val SOURCES_LIMIT = 20
        private const val MAX_PAGE_SIZE = 50

        /** Numerischer Versionsvergleich (CalVer). */
        fun cmp(
            a: String,
            b: String,
        ): Int {
            val x = a.split(Regex("\\D+")).filter { it.isNotEmpty() }.map { it.toLong() }
            val y = b.split(Regex("\\D+")).filter { it.isNotEmpty() }.map { it.toLong() }
            return (0 until maxOf(x.size, y.size)).map { (x.getOrElse(it) { 0 }).compareTo(y.getOrElse(it) { 0 }) }.firstOrNull { it != 0 }
                ?: 0
        }
    }
}
