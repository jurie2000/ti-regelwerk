package de.tiregelwerk.sync.sections.umsetzung

import org.jsoup.Jsoup
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** Eine Zeile der Dokumentenhistorie: Version und Stand (ISO-Datum, `null`, wenn nicht lesbar). */
data class HistoryEntry(
    val version: String,
    val date: String?,
)

/**
 * Kopfdaten einer Quelle (Titel, Dokumentenhistorie), die vor der ersten nummerierten Überschrift stehen und in den
 * Abschnitten fehlen. [releaseDate] ist der Stand der ersten Zeile der abgerufenen Version (Freigabe), nicht ein späterer
 * redaktioneller Nachtrag.
 */
data class DocMeta(
    val source: String,
    val version: String?,
    val url: String,
    val title: String?,
    val releaseDate: String?,
    val history: List<HistoryEntry>,
) {
    companion object {
        private val DMY = Regex("""^(\d{1,2})\.(\d{1,2})\.(\d{2}|\d{4})$""")

        /** `dd.mm.yy` und `dd.mm.yyyy` als ISO-Datum; Zweistellige Jahre zählen als 20yy. */
        fun isoDate(raw: String): String? {
            val m = DMY.matchEntire(raw.trim()) ?: return null
            val year = m.groupValues[3].let { if (it.length == 2) "20$it" else it }.toInt()
            return try {
                LocalDate.of(year, m.groupValues[2].toInt(), m.groupValues[1].toInt()).toString()
            } catch (e: DateTimeParseException) {
                null
            } catch (e: java.time.DateTimeException) {
                null
            }
        }

        fun fromHtml(
            html: String,
            source: String,
            version: String?,
            url: String,
        ): DocMeta {
            val doc = Jsoup.parse(html)
            val title =
                doc
                    .title()
                    .substringBefore(" | ")
                    .trim()
                    .ifEmpty { null }
            val table =
                doc.select("table").firstOrNull { t ->
                    val head =
                        t
                            .select("tr")
                            .firstOrNull()
                            ?.select("th, td")
                            ?.map { it.text().trim() }
                            .orEmpty()
                    head.size >= 2 && head[0].startsWith("Version") && head[1].startsWith("Stand")
                }
            var last = ""
            val history =
                table?.select("tr")?.drop(1).orEmpty().mapNotNull { row ->
                    val cells = row.select("td").map { it.text().trim() }
                    if (cells.size < 2 || cells[1].isEmpty()) return@mapNotNull null
                    if (cells[0].isNotEmpty()) last = cells[0]
                    if (last.isEmpty()) null else HistoryEntry(last, isoDate(cells[1]))
                }
            return DocMeta(source, version, url, title, history.firstOrNull { it.version == version }?.date, history)
        }
    }
}
