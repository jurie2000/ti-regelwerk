package de.tiregelwerk.sync.klaeren.umsetzung

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TextTest {
    @Test
    fun `tokens lösen Umlaute auf, ignorieren Groß- und Kleinschreibung und trennen an allem anderen`() {
        assertEquals(listOf("groesse", "uebertragung", "aeoeue", "ss"), tokens("Größe Übertragung ÄÖÜ ß"))
        assertEquals(listOf("ist", "beispiel", "terminal", "ok"), tokens("Ist (Beispiel-Terminal), ok!?"))
        assertEquals(emptyList(), tokens(""))
        assertEquals(emptyList(), tokens("日本語 !!! 😀"))
        assertEquals(listOf("caf"), tokens("Café"))
    }

    @Test
    fun `ein Tippfehler ist ein Fehler bei Wörtern bis acht Zeichen, zwei ab neun`() {
        assertTrue(similar("beispiel", "beispial"))
        assertFalse(similar("beispiel", "beispaal"))
        assertTrue(similar("beispielzugang", "beispielzugnag"))
        assertFalse(similar("beispielzugang", "beispielzugsss"))
        assertTrue(similar("beispielzugang", "beispielzugan"))
    }

    @Test
    fun `Wörter unter sechs Zeichen, gleiche Wörter und stark verschiedene Längen sind nie ähnlich`() {
        assertFalse(similar("abcde", "abcdf"))
        assertFalse(similar("bz", "bt"))
        assertFalse(similar("beispiel", "beispiel"))
        assertTrue(similar("abcdef", "abcdeg"))
        assertFalse(similar("beisp", "beispiel"))
        assertFalse(similar("beispielzugang", "beispielzugangsss"))
    }

    @Test
    fun `Inhaltswörter lassen Funktionswörter, Modus, kurze Wörter und Doppelte weg, Kürzel bleiben`() {
        assertEquals(listOf("tls"), contentWords(tokens("neu TLS ist ok")))
        assertEquals(listOf("kartenterminal"), contentWords(tokens("Das Kartenterminal und das Kartenterminal bitte nochmal anschauen")))
        assertEquals(emptyList(), contentWords(tokens("spec korrektur neu")))
    }
}
