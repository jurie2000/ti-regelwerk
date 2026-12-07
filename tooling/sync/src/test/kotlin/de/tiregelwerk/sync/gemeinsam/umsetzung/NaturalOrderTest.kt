package de.tiregelwerk.sync.gemeinsam.umsetzung

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NaturalOrderTest {
    private fun sorted(ids: List<String>) = ids.sortedWith(NaturalOrder)

    @Test
    fun `Zahlenteile zählen als Zahl`() {
        assertEquals(listOf("K-2", "K-002a", "K-10", "K-10a", "X"), sorted(listOf("K-10a", "X", "K-10", "K-002a", "K-2")))
        assertEquals(listOf("4.2", "4.10", "10.1"), sorted(listOf("10.1", "4.10", "4.2")))
    }

    @Test
    fun `gleicher Zahlwert mit führenden Nullen und leere IDs haben eine feste Reihenfolge`() {
        assertTrue(NaturalOrder.compare("K-03", "K-3") != 0)
        assertEquals(0, NaturalOrder.compare("K-3", "K-3"))
        val ids = listOf("K-3", "K-03", "", "K-003")
        assertEquals(sorted(ids), sorted(ids.reversed()))
        assertEquals("", sorted(ids).first())
    }

    @Test
    fun `Reihenfolge hängt nicht von der Eingabe ab, auch bei Ziffer gegen Buchstabe und Nicht-ASCII-Ziffer`() {
        val ids = listOf("\u0663", "10", "A")
        val expected = sorted(ids)
        val permutations = ids.flatMap { a -> (ids - a).flatMap { b -> (ids - a - b).map { c -> listOf(a, b, c) } } }
        assertEquals(6, permutations.toSet().size)
        permutations.forEach { assertEquals(expected, sorted(it), "Eingabe $it") }
        assertTrue(NaturalOrder.compare("1", "A") < 0, "Ziffer vor Buchstabe wie im Zeichensatz")
    }

    @Test
    fun `sehr lange Ziffernfolgen laufen nicht über`() {
        assertEquals(listOf("K-9", "K-12345678901234567890"), sorted(listOf("K-12345678901234567890", "K-9")))
    }
}
