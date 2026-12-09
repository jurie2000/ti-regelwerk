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
}
