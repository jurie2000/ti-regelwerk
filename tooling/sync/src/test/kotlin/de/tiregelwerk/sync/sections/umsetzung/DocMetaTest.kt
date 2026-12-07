package de.tiregelwerk.sync.sections.umsetzung

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DocMetaTest {
    private fun html(
        rows: String,
        head: String = "<tr><th>Version</th><th>Stand</th><th>Kap.</th><th>Grund</th><th>Bearbeitung</th></tr>",
    ) = "<html><head><title>Spezifikation Konnektor | gemSpecPages – Spezifikationen</title></head><body>" +
        "<table><tr><td>Anderes</td></tr></table><table>$head$rows</table></body></html>"

    private fun meta(
        rows: String,
        version: String? = "5.28.0",
    ) = DocMeta.fromHtml(html(rows), "gemSpec_Kon", version, "https://x/")

    @Test
    fun `Datumsformate werden zu ISO-Datum`() {
        assertEquals("2008-03-26", DocMeta.isoDate("26.03.08"))
        assertEquals("2026-07-22", DocMeta.isoDate("22.07.2026"))
        assertEquals("2026-01-05", DocMeta.isoDate(" 5.1.2026 "))
        assertNull(DocMeta.isoDate("31.02.2026"))
        assertNull(DocMeta.isoDate("2026-07-22"))
        assertNull(DocMeta.isoDate("Freigegeben"))
    }

    @Test
    fun `Titel ohne Seitennamen, Freigabe ist die erste Zeile der Version`() {
        val m =
            meta(
                "<tr><td>5.27.0</td><td>21.01.2026</td><td></td><td>a</td><td>gematik</td></tr>" +
                    "<tr><td></td><td>29.01.2026</td><td></td><td>Nachtrag</td><td>gematik</td></tr>" +
                    "<tr><td>5.28.0</td><td>22.07.2026</td><td></td><td>b</td><td>gematik</td></tr>" +
                    "<tr><td></td><td>01.08.2026</td><td></td><td>Redaktion</td><td>gematik</td></tr>",
            )
        assertEquals("Spezifikation Konnektor", m.title)
        assertEquals("2026-07-22", m.releaseDate)
        assertEquals(
            listOf("5.27.0" to "2026-01-21", "5.27.0" to "2026-01-29", "5.28.0" to "2026-07-22", "5.28.0" to "2026-08-01"),
            m.history.map { it.version to it.date },
        )
    }

    @Test
    fun `unbekannte Version, fehlende oder andere Tabelle ergeben kein Freigabedatum`() {
        assertNull(meta("<tr><td>1.0.0</td><td>01.01.2026</td></tr>").releaseDate)
        assertNull(meta("<tr><td>5.28.0</td><td>kein Datum</td></tr>").releaseDate)
        assertNull(meta("<tr><td>5.28.0</td><td>01.01.2026</td></tr>", version = null).releaseDate)
        val none = DocMeta.fromHtml("<html><head><title>T</title></head><body><p>x</p></body></html>", "q", "1.0.0", "u")
        assertEquals(DocMeta("q", "1.0.0", "u", "T", null, emptyList()), none)
        assertNull(
            DocMeta
                .fromHtml(
                    html("<tr><td>5.28.0</td><td>01.01.2026</td></tr>", head = "<tr><th>Datum</th><th>Name</th></tr>"),
                    "q",
                    "5.28.0",
                    "u",
                ).releaseDate,
        )
    }
}
