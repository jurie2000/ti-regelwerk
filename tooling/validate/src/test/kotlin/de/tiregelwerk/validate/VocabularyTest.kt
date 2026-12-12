package de.tiregelwerk.validate

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals

class VocabularyTest {
    private fun read(yaml: String): Vocabulary {
        val file = Files.createTempFile("vocabulary", ".yaml")
        file.writeText(yaml)
        return Vocabulary.read(file)
    }

    @Test
    fun `synonyms nennen Abkürzungen und verbotene Wörter mit ihrem Begriff`() {
        val v =
            read(
                "terms:\n  - {term: Konnektor, forbidden: [Connector]}\n  - {term: eHealth-Kartenterminal, aliasOnly: [KT, eHealth-KT], forbidden: [Kartenleser]}\n  - {term: Pairing-Block}\n",
            )

        assertEquals(
            listOf(
                "Connector" to "Konnektor",
                "KT" to "eHealth-Kartenterminal",
                "eHealth-KT" to "eHealth-Kartenterminal",
                "Kartenleser" to "eHealth-Kartenterminal",
            ),
            v.synonyms,
        )
    }

    @Test
    fun `ein Eintrag ohne term ist ein Fehler, ohne terms gibt es keine Synonyme`() {
        assertContains(
            assertThrows<IllegalArgumentException> {
                read("terms:\n  - {source: x}\n")
            }.message!!,
            "jeder Eintrag unter terms braucht ein Feld term",
        )
        assertEquals(emptyList(), read("forbiddenKeywords: [MUSS]\n").synonyms)
    }

    @Test
    fun `die echte Datei liest sich mit Synonymen`() {
        assertEquals(true, Vocabulary.read(Path.of("../../rules/vocabulary.yaml")).synonyms.isNotEmpty())
    }

    private fun refs(text: String) = read("terms: []\n").violations(text).filter { it.startsWith("Abschnittsverweis") }

    @Test
    fun `Abschnittsverweise werden in allen Schreibweisen gefunden`() {
        fun msg(found: String) = "Abschnittsverweis '$found' im Text, die Fundstelle gehört in section"
        assertEquals(listOf(msg("Kap. 6.1.2")), refs("Laut Kap. 6.1.2 gilt das."))
        assertEquals(listOf(msg("KAPITEL 4")), refs("KAPITEL 4 regelt das."))
        assertEquals(listOf(msg("Abschn. A.1")), refs("Wie in Abschn. A.1 gilt das."))
        assertEquals(listOf(msg("Anhang A.1")), refs("Laut Anhang A.1 gilt das."))
        assertEquals(listOf(msg("Kapitel 6.1")), refs("Das gilt nach Kapitel 6.1."), "der Satzpunkt gehört nicht zum Verweis")
        assertEquals(listOf(msg("Kapitel 3"), msg("Abschnitt 4.1")), refs("Kapitel 3 und Abschnitt 4.1 nennen das."))
    }

    @Test
    fun `Wortteile, Texte ohne Nummer und Anhang ohne Unterpunkt sind kein Abschnittsverweis`() {
        listOf(
            "Kapitelmarke 6.1 gilt.",
            "Unterabschnitt 3 gilt.",
            "Der Abschnitt eins gilt.",
            "Ein Kapitel ohne Nummer gilt.",
            "Anhang A gilt.",
        ).forEach { assertEquals(emptyList(), refs(it), it) }
    }
}
