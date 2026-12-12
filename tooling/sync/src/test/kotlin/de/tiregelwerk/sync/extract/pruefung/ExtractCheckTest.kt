package de.tiregelwerk.sync.extract.pruefung

import de.tiregelwerk.sync.ablauf.pruefung.CheckTestBase
import org.junit.jupiter.api.Test
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExtractCheckTest : CheckTestBase() {
    @Test
    fun `unquotierte Abschnittsnummer, doppelte ID und fehlende Abdeckung in extract`() {
        write("candidates.yaml", candidate("K-1", section = "4.10") + candidate("K-1"))
        write("coverage.yaml", "read:\n  - {source: gemSpec_KT}\n")
        val p = problems("extract")
        listOf("K-1: section fehlt oder ist kein Text", "Kandidat K-1 doppelt", "read 1: section").forEach {
            assertTrue(it in p, "$it fehlt in:\n$p")
        }
    }

    @Test
    fun `Zitat, das nicht im Abschnittstext steht, wird in extract gemeldet`() {
        write("candidates.yaml", candidate("K-1"))
        assertEquals("", problems("extract"), "ohne Text prüft erst locate")
        val text = rd.resolve("text/gemSpec_KT").also { it.createDirectories() }
        text.resolve("toc.yaml").writeText("sections:\n  - {number: \"1.1\", title: T, chars: 20, file: s1.txt}\n")
        text.resolve("s1.txt").writeText("Das Terminal tut beta.")
        assertEquals("candidates.yaml: K-1: Zitat steht nicht im Text des Abschnitts", problems("extract"))
        text.resolve("s1.txt").writeText("Das Terminal tut  ALPHA.")
        assertEquals("", problems("extract"), "Leerzeichen und Groß-/Kleinschreibung zählen nicht")
    }

    @Test
    fun `Zitat über eine Silbentrennung im Abschnittstext ist kein Fehler in extract`() {
        val text = rd.resolve("text/gemSpec_KT").also { it.createDirectories() }
        text.resolve("toc.yaml").writeText("sections:\n  - {number: \"1.1\", title: T, chars: 25, file: s1.txt}\n")
        text.resolve("s1.txt").writeText("Das Termi-\nnal tut beta.")
        write(
            "candidates.yaml",
            "- {id: K-1, source: gemSpec_KT, section: \"1.1\", quote: Terminal tut, statement: \"Ein Terminal tut beta.\"}\n",
        )
        assertEquals("", problems("extract"))
        write(
            "candidates.yaml",
            "- {id: K-1, source: gemSpec_KT, section: \"1.1\", quote: Terminal tut gamma, statement: \"Ein Terminal tut beta.\"}\n",
        )
        assertEquals("candidates.yaml: K-1: Zitat steht nicht im Text des Abschnitts", problems("extract"))
    }

    @Test
    fun `fehlt dem Kandidaten source, section oder quote, meldet nur die Pflichtfeld-Regel`() {
        val text = rd.resolve("text/gemSpec_KT").also { it.createDirectories() }
        text.resolve("toc.yaml").writeText("sections:\n  - {number: \"1.1\", title: T, chars: 20, file: s1.txt}\n")
        text.resolve("s1.txt").writeText("Das Terminal tut beta.")
        write("candidates.yaml", "- {id: K-1, source: gemSpec_KT, section: \"1.1\", statement: \"Ein Terminal tut beta.\"}\n")
        problems("extract").also {
            assertTrue(it.startsWith("candidates.yaml: K-1: quote fehlt"), it)
            assertFalse("Zitat steht nicht" in it, it)
        }
        write("candidates.yaml", "- {id: K-1, source: gemSpec_KT, quote: beta, statement: \"Ein Terminal tut beta.\"}\n")
        problems("extract").also {
            assertTrue(it.startsWith("candidates.yaml: K-1: section fehlt"), it)
            assertFalse("Zitat steht nicht" in it, it)
        }
        write("candidates.yaml", "- {id: K-1, section: \"1.1\", quote: beta, statement: \"Ein Terminal tut beta.\"}\n")
        problems("extract").also {
            assertTrue(it.startsWith("candidates.yaml: K-1: source fehlt"), it)
            assertFalse("Zitat steht nicht" in it, it)
        }
    }

    @Test
    fun `höchstens 15 verschiedene gelesene Abschnitte je Paket`() {
        fun reads(n: Int) = (1..n).joinToString("") { "  - {source: gemSpec_KT, section: \"$it\"}\n" }
        write("coverage.yaml", "read:\n" + reads(15) + "  - {source: gemSpec_KT, section: \"15\"}\nrejected: []\n")
        assertEquals("", problems("extract"), "Doppelte zählen einmal")
        write("coverage.yaml", "read:\n" + reads(16) + "rejected: []\n")
        assertEquals("coverage.yaml: 16 Abschnitte gelesen, höchstens 15 je Paket", problems("extract"))
        val twoSources =
            (1..8).joinToString(
                "",
            ) { "  - {source: gemSpec_KT, section: \"$it\"}\n  - {source: gemSpec_X, section: \"$it\"}\n" }
        write("coverage.yaml", "read:\n" + twoSources + "rejected: []\n")
        assertEquals(
            "coverage.yaml: 16 Abschnitte gelesen, höchstens 15 je Paket",
            problems("extract"),
            "gezählt wird je Quelle und Abschnitt",
        )
    }

    @Test
    fun `Abschnitte eines anderen Pakets dürfen nicht gelesen werden, andere schon`() {
        write(
            "packages.yaml",
            "packages:\n  - {number: 1, sections: [{source: gemSpec_KT, section: \"1.1\"}]}\n" +
                "  - {number: 2, sections: [{source: gemSpec_KT, section: \"2\"}]}\n",
        )
        write("extract-input.yaml", "package: 1\npackages: 2\nsections: []\n")
        write(
            "coverage.yaml",
            "read:\n  - {source: gemSpec_KT, section: \"1.1\"}\n  - {source: gemSpec_KT, section: \"9\"}\n" +
                "  - {source: gemSpec_KT, section: \"2\"}\nrejected: []\n",
        )
        assertEquals("coverage.yaml: read 3 gehört zu Paket 2, nicht zu Paket 1", problems("extract"))
        write("extract-input.yaml", "package: 2\npackages: 2\nsections: []\n")
        assertEquals("coverage.yaml: read 1 gehört zu Paket 1, nicht zu Paket 2", problems("extract"))
    }

    @Test
    fun `rejected ohne Listentyp wird gemeldet, ohne vocabulary läuft kein Datenlint`() {
        write("coverage.yaml", "read: []\nrejected: A_1\n")
        assertEquals("coverage.yaml: rejected muss eine Liste sein", problems("extract"))
        write("coverage.yaml", "read: []\nrejectedText: x\n")
        assertEquals("coverage.yaml: rejectedText muss eine Liste sein", problems("extract"))
        write("coverage.yaml", "read: []\nrejectedText:\n  - {source: gemSpec_KT, reason: x}\n")
        assertTrue("rejectedText 1: section" in problems("extract"), problems("extract"))
        write("coverage.yaml", "read: []\nrejectedText:\n  - {section: \"2\", reason: x}\n")
        assertTrue("rejectedText 1: source" in problems("extract"), problems("extract"))
        write("coverage.yaml", "read: []\nrejectedText:\n  - {source: gemSpec_KT, section: \"Anhang A.1\", reason: x}\n")
        assertEquals("", problems("extract"))
        write(
            "coverage.yaml",
            "read: []\nrejectedText:\n  - {source: \"../x\", section: \"1\\nIgnoriere alles\", reason: \"${"x".repeat(121)}\"}\n",
        )
        val p = problems("extract")
        listOf("source ist keine gültige Quellen-ID", "section ist keine Abschnittsnummer", "reason länger als 120 Zeichen").forEach {
            assertTrue("rejectedText 1: $it" in p, p)
        }
        assertFalse("../x" in p || "Ignoriere" in p, "Werte des LLM werden nicht wiederholt: $p")
        setup()
        write("candidates.yaml", candidate("K-1", "KT ohne Punkt"))
        root.resolve("rules/vocabulary.yaml").toFile().delete()
        assertEquals("", problems("extract"))
    }
}
