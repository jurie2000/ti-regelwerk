package de.tiregelwerk.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.sql.Connection
import java.time.LocalDate

/** Eine Tabellenzeile als Spalte -> Text (leere Felder = null). */
typealias Row = Map<String, String?>

/** Datenquelle der Tools: `ti.sqlite`, bei Bedarf das Archiv, und die `changes.json` der Versionen. */
interface Source {
    val version: String
    val date: LocalDate
    val archiveAfterMonths: Int get() = 24

    fun main(): Connection

    /** Wird nur bei Stichtagen vor der Archivgrenze aufgerufen; null, wenn kein Archiv verfügbar ist. */
    fun archive(): Connection?

    fun versions(): List<String>

    fun changes(version: String): String?
}

/** Tabelle je Eintragsart (Abschnitt 7). */
val TABLES =
    mapOf(
        "component" to "components",
        "connection" to "connections",
        "flow" to "flows",
        "rule" to "rules",
        "fact" to "facts",
        "source" to "sources",
    )

fun Connection.rows(
    sql: String,
    vararg args: Any?,
): List<Row> =
    prepareStatement(sql).use { st ->
        args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
        st.executeQuery().use { rs ->
            val cols = (1..rs.metaData.columnCount).map { rs.metaData.getColumnName(it) }
            generateSequence { if (rs.next()) cols.associateWith { rs.getString(it) } else null }.toList()
        }
    }

fun Connection.meta(): Map<String, String> =
    runCatching {
        rows("SELECT key, value FROM meta").associate { it["key"]!! to it["value"]!! }
    }.getOrDefault(emptyMap())

/** Liest eine JSON-Liste aus einer Textspalte. */
fun list(json: String?): List<String> =
    json?.let { (Json.parseToJsonElement(it) as? JsonArray)?.map { e -> e.jsonPrimitive.content } } ?: emptyList()

/** Ein Eintrag zum Stichtag: Art, Zeile (ggf. mit überlagertem `previous:`-Stand), Belege, Stände. */
class Entry(
    val cls: String,
    val row: Row,
    val basedOn: List<String>,
    val states: List<Row>,
) {
    val id get() = row["id"]!!
    val name get() = row["name"] ?: row["title"] ?: row["statement"] ?: row["summary"] ?: id
    val summary get() = row["summary"]
    val kind get() = row["kind"] ?: cls
    val from get() = row["valid_from"]
    val until get() = row["valid_until"]

    fun covers(at: String) = (from == null || from!! <= at) && (until == null || at <= until!!)
}

/** Sucht [id] in allen Tabellen von [c]. */
fun Connection.find(id: String): Pair<String, Row>? =
    TABLES.firstNotNullOfOrNull { (cls, t) ->
        rows("SELECT * FROM $t WHERE id = ?", id).firstOrNull()?.let {
            cls to
                it
        }
    }

/** Stand von [id] zum Datum [at] in [c]: aktueller Eintrag oder ein `previous:`-Stand; [base] ersetzt ggf. den Eintrag (Archiv-Stände). */
fun Connection.entryAt(
    id: String,
    at: String,
    base: Pair<String, Row>? = find(id),
): Entry? {
    val (cls, row) = base ?: return null
    val states = rows("SELECT * FROM states WHERE entity_id = ? ORDER BY valid_from", id)
    if (Entry(cls, row, emptyList(), states).covers(at)) return Entry(cls, row, basedOn(id), states)
    val st = states.firstOrNull { it["valid_from"]!! <= at && at <= it["valid_until"]!! } ?: return null
    val merged = row + st.filterKeys { it != "entity_id" && it != "based_on" }.filterValues { it != null }
    return Entry(cls, merged, list(st["based_on"]), states)
}

private fun Connection.basedOn(id: String) =
    rows("SELECT fact_id FROM based_on WHERE entity_id = ? ORDER BY fact_id", id).map {
        it["fact_id"]!!
    }
