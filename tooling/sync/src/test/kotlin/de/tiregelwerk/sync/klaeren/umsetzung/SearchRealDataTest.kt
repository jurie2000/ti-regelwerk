package de.tiregelwerk.sync.klaeren.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.Catalogs
import de.tiregelwerk.validate.Vocabulary
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Rauchprüfung gegen die echten Daten und das echte Vokabular des Repos. Sie prüft nur, dass die Suche mit dem echten Bestand
 * läuft und Treffer liefert. Die einzelnen Fälle stehen in [SearchTest] am kleinen Beispielbestand.
 */
class SearchRealDataTest {
    private val repo = Path.of("../..")
    private val data = Catalogs.load(repo)
    private val synonyms = Vocabulary.read(repo.resolve("rules/vocabulary.yaml")).synonyms.map { Synonym(it.first, it.second) }

    private fun search(text: String) = Search(data, synonyms).run(text)

    @Test
    fun `ein Satz mit zwei Komponenten des Bestands findet beide und ihre Verbindung`() {
        val connection = data.connections.first()
        val names = listOf(connection.a.component, connection.b.component).map { id -> data.components.first { it.id == id }.name }
        val e = search("Die Verbindung zwischen ${names[0]} und ${names[1]} stimmt nicht")

        assertEquals(
            setOf(connection.a.component, connection.b.component),
            e.hits
                .filter {
                    it.entry.kind == Kind.COMPONENT
                }.map { it.entry.id }
                .toSet(),
        )
        assertTrue(e.links.any { it.connection.id == connection.id && it.ends == Ends.BOTH })
    }

    @Test
    fun `das echte Vokabular liefert Synonyme, und ein verbotenes Wort führt zum Begriff`() {
        val (word, term) =
            synonyms.first { s ->
                data.components.any { it.name == s.term } &&
                    data.components.none { c -> c.aliases.any { it.equals(s.word, true) } }
            }
        assertTrue(search("Ist $word schon aufgenommen").hits.any { it.how == How.SYNONYM && it.entry.name == term })
    }

    @Test
    fun `ein erfundener Begriff findet nichts`() {
        val e = search("Ist Quantenschlüsselverteilung schon aufgenommen")
        assertEquals(emptyList(), e.hits)
        assertEquals(emptyList(), e.facts)
        assertEquals(listOf("quantenschluesselverteilung"), e.unrecognized)
    }
}
