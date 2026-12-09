package de.tiregelwerk.sync.klaeren.umsetzung

import de.tiregelwerk.model.Catalog
import de.tiregelwerk.model.CatalogLoader
import de.tiregelwerk.sync.copyFixtureData
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Vage Sätze gegen den kleinen Beispieldatenbestand: Beispielterminal und Beispielzugang mit einer Verbindung. */
class SearchTest {
    @TempDir
    lateinit var root: Path

    private lateinit var data: Catalog

    @BeforeEach
    fun setup() {
        copyFixtureData(root)
        data = CatalogLoader.loadTree(root.resolve("data"))
    }

    private fun search(
        text: String,
        catalog: Catalog = data,
        synonyms: List<Synonym> = emptyList(),
    ) = Search(catalog, synonyms).run(text)

    private fun Evidence.words(how: String) = hits.filter { it.how == how }.map { it.word to it.entry.id }

    @Test
    fun `beide Komponenten genannt ergibt die Verbindung mit beiden Enden`() {
        val e = search("Verbindung zwischen Beispielterminal und Beispielzugang stimmt nicht")

        assertEquals(
            setOf("bsp-terminal", "bsp-zugang"),
            e.hits
                .filter { it.entry.kind == "component" }
                .map { it.entry.id }
                .toSet(),
        )
        assertEquals(listOf("bsp-terminal-zugang" to "both"), e.links.map { it.connection.id to it.ends })
        assertEquals(emptyList(), e.unlinkedPairs)
        assertTrue(e.hits.all { it.how == "exact" })
    }

    @Test
    fun `nur eine Komponente nennt ihre Verbindungen mit einem Ende, Alias und Name treffen gleich`() {
        listOf("Beispielterminal", "das BT", "Beispiel-KT").forEach {
            val e = search("Ergänze Information zum $it")
            assertEquals(listOf("bsp-terminal"), e.hits.map { h -> h.entry.id }.distinct(), it)
            assertEquals(listOf("bsp-terminal-zugang" to "one"), e.links.map { l -> l.connection.id to l.ends }, it)
        }
    }

    @Test
    fun `zwei Komponenten ohne Verbindung stehen als Paar ohne Verbindung`() {
        val e = search("Beispielterminal und Beispielzugang", data.copy(connections = emptyList()))
        assertEquals(listOf(listOf("bsp-terminal", "bsp-zugang")), e.unlinkedPairs)
        assertEquals(emptyList(), e.links)
    }

    @Test
    fun `Tippfehler werden als similar markiert, kurze Wörter nie`() {
        assertEquals(listOf("beispielterminl" to "bsp-terminal"), search("Beispielterminl stimmt nicht").words("similar"))
        assertEquals(emptyList(), search("bz").words("similar"))
        assertEquals(emptyList(), search("Beispielzugangsss weit weg").words("similar").filter { it.second == "bsp-terminal" })
    }

    @Test
    fun `Synonyme aus dem Vokabular führen zum Begriff`() {
        val e = search("Ist das Lesegerät aufgenommen", synonyms = listOf(Synonym("Lesegerät", "Beispielterminal")))
        assertEquals(listOf("lesegeraet" to "bsp-terminal"), e.words("synonym"))
    }

    @Test
    fun `ein unbekannter Name trifft nichts und steht unter unrecognized`() {
        val e = search("Ergänze Information zum Erfundenen Gerät")
        assertEquals(emptyList(), e.hits)
        assertEquals(listOf("erfundenen", "geraet"), e.unrecognized)
    }

    @Test
    fun `Kennungen zählen nicht als Namen und nennen ihren Fakt`() {
        val e = search("korrektur F-BSP-001")
        assertEquals(emptyList(), e.hits)
        assertEquals(listOf("F-BSP-001"), e.facts.filter { it.named }.map { it.id })
        assertEquals(emptyList(), e.unrecognized)
    }

    @Test
    fun `eine Eintragskennung trifft ihren Eintrag mit how id, auch eine Quellenkennung`() {
        val e = search("korrektur bsp-terminal-zugang gemSpec_Beispiel")
        assertEquals(
            listOf("bsp-terminal-zugang" to "connection", "gemSpec_Beispiel" to "source"),
            e.hits.map {
                it.entry.id to
                    it.entry.kind
            },
        )
        assertTrue(e.hits.all { it.how == "id" })
        assertEquals(emptyList(), e.links)
    }

    @Test
    fun `Fakten treffen mit zwei Inhaltswörtern, bei einem einzigen Inhaltswort reicht eines`() {
        assertEquals("F-BSP-002", search("Terminal und Zugang kommunizieren per SICCT").facts.first().id)
        assertEquals(emptyList(), search("Zugang Quatsch").facts)
        assertTrue(search("SICCT").facts.any { it.id == "F-BSP-002" || it.id == "F-BSP-003" })
    }

    @Test
    fun `Funktionswörter, Modus und Bitten sind keine Inhaltswörter`() {
        assertEquals(emptyList(), search("Ist das schon aufgenommen, bitte nochmal anschauen").unrecognized)
        assertEquals(emptyList(), search("neu spec korrektur").unrecognized)
        assertEquals(
            Evidence(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList()),
            search(""),
        )
    }

    @Test
    fun `Umlaute und Groß- und Kleinschreibung spielen keine Rolle`() {
        assertEquals(tokens("Größe Übertragung ÄÖÜ ß"), listOf("groesse", "uebertragung", "aeoeue", "ss"))
        assertEquals(search("BEISPIELTERMINAL").hits.map { it.entry.id }, search("beispielterminal").hits.map { it.entry.id })
    }

    @Test
    fun `lange Listen werden gekürzt und das Feld truncated nennt sie`() {
        val many = data.copy(rules = List(7) { i -> data.rules.first().let { it.copy(id = "regel-$i") } })
        val e = search("Beispielterminal und Beispielzugang", many)
        assertEquals(5, e.rules.size)
        assertTrue("rules" in e.truncated)
        assertFalse("links" in e.truncated)
    }
}
