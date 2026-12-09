package de.tiregelwerk.sync.klaeren.umsetzung

import de.tiregelwerk.sync.triage.umsetzung.Triage
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Vage Sätze gegen die echten Daten des Repos. Geprüft werden nur Treffer, die zum Kern des Bestands gehören. */
class SearchRealDataTest {
    private val data = Triage.data(Path.of("../.."))
    private val synonyms = listOf(Synonym("Kartenleser", "eHealth-Kartenterminal"), Synonym("Kartenlesegerät", "eHealth-Kartenterminal"))

    private fun search(text: String) = Search(data, synonyms).run(text)

    private fun ids(e: Evidence) = e.hits.map { it.entry.id }.distinct()

    @Test
    fun `Verbindung zwischen Konnektor und Kartenterminal findet beide Komponenten und die Verbindung`() {
        val e = search("Die Verbindung zwischen Konnektor und Kartenterminal stimmt nicht")

        assertEquals(setOf("konnektor", "ehealth-kartenterminal"), ids(e).toSet())
        assertEquals(listOf("konnektor-ehealth-kartenterminal" to "both"), e.links.map { it.connection.id to it.ends })
        assertTrue(
            e.links
                .single()
                .connection.sources
                .containsAll(listOf("gemSpec_KT", "gemSpec_Kon")),
        )
    }

    @Test
    fun `Kartenleser führt über das Vokabular zum eHealth-Kartenterminal`() {
        assertEquals(listOf("ehealth-kartenterminal"), ids(search("Ist der Kartenleser schon aufgenommen")))
    }

    @Test
    fun `Pairing trifft den Ablauf über einen Namensteil, Konektor ist ein Tippfehler`() {
        assertTrue(search("Pairing").hits.any { it.entry.id == "initiales-pairing" && it.how == "part" })
        assertTrue(search("Ergänze Information zu Konektor").hits.any { it.entry.id == "konnektor" && it.how == "similar" })
    }

    @Test
    fun `TLS findet Fakten ohne Eintrag, ein erfundener Begriff findet nichts`() {
        assertTrue(search("Ist TLS schon aufgenommen").facts.isNotEmpty())
        val none = search("Ist Quantenschlüsselverteilung schon aufgenommen")
        assertEquals(emptyList(), none.hits)
        assertEquals(emptyList(), none.facts)
        assertEquals(listOf("quantenschluesselverteilung"), none.unrecognized)
    }
}
