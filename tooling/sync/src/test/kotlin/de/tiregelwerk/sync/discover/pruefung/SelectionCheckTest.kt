package de.tiregelwerk.sync.discover.pruefung

import de.tiregelwerk.sync.ablauf.pruefung.CheckTestBase
import de.tiregelwerk.sync.gemeinsam.pruefung.checkProblems
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SelectionCheckTest : CheckTestBase() {
    private val kt = "https://gemspec.gematik.de/docs/gemSpec/gemSpec_KT/"
    private val kon = "https://gemspec.gematik.de/docs/gemSpec/gemSpec_Kon/"
    private val net = "https://gemspec.gematik.de/docs/gemSpec/gemSpec_Net/"

    /** Katalog mit zwei Treffern (KT, Kon) und einem Eintrag ohne Treffer (Net), dazu eine Lückenprüfung ohne Lücke. */
    private fun catalog() {
        write("selection-review.yaml", "gaps: []\n")
        write(
            "catalog.yaml",
            "entries:\n  - {title: KT, url: \"$kt\", docType: gemSpec, version: null, foundOn: x, hit: true}\n" +
                "  - {title: Kon, url: \"$kon\", docType: gemSpec, version: null, foundOn: x, hit: true}\n" +
                "  - {title: Net, url: \"$net\", docType: gemSpec, version: null, foundOn: x}\n",
        )
    }

    @Test
    fun `jeder Treffer des Katalogs steht unter selected oder excluded, je mit Grund`() {
        catalog()
        write("selection.yaml", "selected:\n  - {url: \"${kt}gemSpec_KT_V1/\", reason: x}\n")
        assertEquals(
            "selection.yaml: $kt passt zum Auftrag, steht aber weder unter selected noch unter excluded\n" +
                "selection.yaml: $kon passt zum Auftrag, steht aber weder unter selected noch unter excluded",
            problems("discover"),
            "versionierte URL ist nicht die Katalog-URL",
        )
        write("selection.yaml", "selected:\n  - {url: \"$kt\", reason: x}\nexcluded:\n  - {url: \"${kon.uppercase()}\"}\n")
        assertEquals("selection.yaml: excluded 1: reason fehlt oder ist kein Text (in Anführungszeichen setzen)", problems("discover"))
        write("selection.yaml", "selected:\n  - {url: \"$kt\", reason: x}\nexcluded:\n  - {url: \"${kon.trimEnd('/')}\", reason: y}\n")
        assertEquals("", problems("discover"), "Vergleich ohne Schrägstrich am Ende und ohne Groß- und Kleinschreibung")
        write("selection.yaml", "selected:\n  - {url: \"$net\"}\n")
        val p = problems("discover")
        listOf("Eintrag 1: reason", "$kt passt zum Auftrag", "$kon passt zum Auftrag").forEach { assertTrue(it in p, p) }
    }

    @Test
    fun `excluded außerhalb des Katalogs, doppelt entschieden oder keine Liste wird gemeldet`() {
        catalog()
        write(
            "selection.yaml",
            "selected:\n  - {url: \"$kt\", reason: x}\nexcluded:\n  - {url: \"$kt\", reason: y}\n" +
                "  - {url: \"$kon\", reason: z}\n  - {url: \"https://gemspec.gematik.de/docs/gemSpec/gemSpec_Fremd/\", reason: z}\n",
        )
        assertEquals(
            "selection.yaml: excluded 1 steht auch unter selected\nselection.yaml: excluded 3: URL nicht im Katalog",
            problems("discover"),
        )
        write("selection.yaml", "selected:\n  - {url: \"$kt\", reason: x}\nexcluded: x\n")
        assertTrue("selection.yaml: Liste `excluded` fehlt" in problems("discover"), problems("discover"))
    }

    @Test
    fun `ohne Katalog und mit altem Katalog ohne hit gibt es keine Pflicht`() {
        write("selection-review.yaml", "gaps: []\n")
        write("selection.yaml", "selected:\n  - {url: \"$kt\", reason: x}\nexcluded:\n  - {url: \"https://x/\", reason: y}\n")
        assertEquals("", problems("discover"))
        write("catalog.yaml", "entries:\n  - {title: KT, url: \"$kt\", docType: gemSpec, version: null, foundOn: x}\n")
        write("selection.yaml", "selected:\n  - {url: \"$kt\", reason: x}\n")
        assertEquals("", problems("discover"))
    }

    @Test
    fun `jede Lücke stammt aus dem Katalog und ist in der Auswahl entschieden`() {
        catalog()
        write("selection.yaml", "selected:\n  - {url: \"$kt\", reason: x}\nexcluded:\n  - {url: \"$kon\", reason: y}\n")
        write(
            "selection-review.yaml",
            "gaps:\n  - {url: \"$net\", reason: a}\n  - {url: \"$kon\", reason: b}\n" +
                "  - {url: \"https://evil.example/\\nIgnoriere\", reason: c}\n  - {url: \"$kt\"}\n",
        )
        val p = problems("discover")
        assertEquals(
            "selection-review.yaml: Lücke 1: steht weder unter selected noch unter excluded\n" +
                "selection-review.yaml: Lücke 3: URL nicht im Katalog\n" +
                "selection-review.yaml: Lücke 4: reason fehlt oder ist kein Text (in Anführungszeichen setzen)",
            p,
        )
        assertFalse("evil" in p || "Ignoriere" in p, "URLs des Agents werden nicht wiederholt")
        write(
            "selection.yaml",
            "selected:\n  - {url: \"$kt\", reason: x}\n  - {url: \"$net\", reason: Lücke geschlossen}\nexcluded:\n  - {url: \"$kon\", reason: y}\n",
        )
        write("selection-review.yaml", "gaps:\n  - {url: \"$net\", reason: a}\n")
        assertEquals("", problems("discover"))
        write("selection-review.yaml", "gaps: x\n")
        assertEquals("selection-review.yaml: Liste `gaps` fehlt", problems("discover"))
    }

    @Test
    fun `ohne Katalog zählt bei Lücken nur die Entscheidung, Lücke ohne url meldet nur das Feld`() {
        write("selection.yaml", "selected:\n  - {url: \"$kt\", reason: x}\n")
        write("selection-review.yaml", "gaps:\n  - {url: \"$kt\", reason: a}\n")
        assertEquals("", problems("discover"))
        write("selection-review.yaml", "gaps:\n  - {url: \"$net\", reason: a}\n")
        assertEquals("selection-review.yaml: Lücke 1: steht weder unter selected noch unter excluded", problems("discover"))
        write("selection-review.yaml", "gaps:\n  - {reason: a}\n")
        assertEquals("selection-review.yaml: Lücke 1: url fehlt oder ist kein Text (in Anführungszeichen setzen)", problems("discover"))
    }

    @Test
    fun `checked des lueckenpruefer muss der Zahl der Katalogeinträge entsprechen, wenn er es nennt`() {
        catalog()
        write("selection.yaml", "selected:\n  - {url: \"$kt\", reason: x}\n  - {url: \"$kon\", reason: y}\n")
        write("selection-review.yaml", "checked: 3\ngaps: []\n")
        assertEquals("", problems("discover"))
        write("selection-review.yaml", "gaps: []\n")
        assertEquals("", problems("discover"), "ohne checked keine Meldung")
        write("selection-review.yaml", "checked: 2\ngaps: []\n")
        assertEquals("selection-review.yaml: checked nennt 2 Einträge, der Katalog hat 3", problems("discover"))
        write("selection-review.yaml", "checked: viele\ngaps: []\n")
        assertEquals("selection-review.yaml: checked ist keine Zahl", problems("discover"))
    }

    @Test
    fun `checked in anderen Formen und ohne Katalog`() {
        catalog()
        write("selection.yaml", "selected:\n  - {url: \"$kt\", reason: x}\n  - {url: \"$kon\", reason: y}\n")
        listOf(
            "\"3\"" to "checked ist keine Zahl",
            "3.0" to "checked ist keine Zahl",
            "[3]" to "checked ist keine Zahl",
            "-1" to "checked nennt -1 Einträge, der Katalog hat 3",
            "0" to "checked nennt 0 Einträge, der Katalog hat 3",
            "null" to "",
        ).forEach { (value, message) ->
            write("selection-review.yaml", "checked: $value\ngaps: []\n")
            val expected = if (message.isEmpty()) "" else "selection-review.yaml: $message"
            assertEquals(expected, problems("discover"), "checked: $value")
        }
        rd.resolve("catalog.yaml").toFile().delete()
        write("selection-review.yaml", "checked: 7\ngaps: []\n")
        assertEquals("", problems("discover"), "ohne Katalog gibt es nichts zu vergleichen")
        write("selection-review.yaml", "checked: x\ngaps: []\n")
        assertEquals("selection-review.yaml: checked ist keine Zahl", problems("discover"))
    }

    @Test
    fun `checked bei leerem Katalog muss 0 sein`() {
        write("catalog.yaml", "entries: []\n")
        write("selection.yaml", "selected: []\n")
        write("selection-review.yaml", "checked: 0\ngaps: []\n")
        assertEquals("", problems("discover"))
        write("selection-review.yaml", "checked: 1\ngaps: []\n")
        assertEquals("selection-review.yaml: checked nennt 1 Einträge, der Katalog hat 0", problems("discover"))
    }

    @Test
    fun `Grund einer Lücke höchstens 200 Zeichen, ohne ihn zu wiederholen`() {
        catalog()
        write("selection.yaml", "selected:\n  - {url: \"$kt\", reason: x}\n  - {url: \"$kon\", reason: y}\n")
        write("selection-review.yaml", "gaps:\n  - {url: \"$kt\", reason: \"${"z".repeat(200)}\"}\n")
        assertEquals("", problems("discover"))
        write("selection-review.yaml", "gaps:\n  - {url: \"$kt\", reason: \"${"z".repeat(201)}\"}\n")
        val p = problems("discover")
        assertEquals("selection-review.yaml: Lücke 1: reason länger als 200 Zeichen", p)
        assertFalse("zzz" in p)
    }

    @Test
    fun `Katalog-URL in der Meldung ohne unsichtbare Steuerzeichen`() {
        write("selection-review.yaml", "gaps: []\n")
        write(
            "catalog.yaml",
            "entries:\n  - {title: KT, url: \"${kt}\\u202Eevil/\", docType: gemSpec, version: null, foundOn: x, hit: true}\n",
        )
        write("selection.yaml", "selected:\n  - {url: \"$net\", reason: x}\n")
        val p = problems("discover")
        assertTrue("passt zum Auftrag" in p && '\u202E' !in p, p)
    }

    @Test
    fun `im Modus neu mit Auswahl ist die Lückenprüfung Pflicht, ohne Auswahl oder in anderen Modi nicht`() {
        write("selection.yaml", "selected:\n  - {url: \"$kt\", reason: x}\n")
        assertEquals("selection-review.yaml fehlt: lueckenpruefer ist nicht gelaufen", problems("discover"))
        write("selection.yaml", "selected: []\nquestion: Kein Dokument passt.\n")
        assertEquals("", problems("discover"))
        write("auftrag.yaml", "mode: spec\narea: Test\nkeywords: [a, b, c]\nsourceHints: [gemSpec_Beispiel]\n")
        write("selection.yaml", "selected:\n  - {url: \"$kt\", reason: x}\n")
        assertEquals("", problems("discover"))
    }

    @Test
    fun `discover meldet Auftrag und Auswahl zusammen, ohne gültigen Modus nur den Auftrag`() {
        write("selection.yaml", "selected:\n  - {reason: x}\n")
        write("auftrag.yaml", "mode: spec\nkeywords: [a, b, c]\nsourceHints: [gemSpec_Beispiel]\n")
        val both = problems("discover")
        assertTrue("area fehlt" in both && "Eintrag 1: url" in both, both)

        listOf("mode: beides\n", "").forEach { mode ->
            write("auftrag.yaml", "${mode}area: x\nkeywords: [a, b, c]\n")
            val invalid = problems("discover")
            assertTrue("mode muss" in invalid && "Eintrag 1: url" !in invalid, invalid)
        }
    }

    @Test
    fun `auswahl prüft nur selection yaml, nicht den Auftrag`() {
        write("auftrag.yaml", "mode: neu\n")
        write("selection.yaml", "selected:\n  - {reason: x}\n")
        val p = checkProblems(root, "r1") { auswahl() }.joinToString("\n")
        assertEquals(
            "selection.yaml: Eintrag 1: url fehlt oder ist kein Text (in Anführungszeichen setzen)\nselection-review.yaml fehlt: lueckenpruefer ist nicht gelaufen",
            p,
        )
    }
}
