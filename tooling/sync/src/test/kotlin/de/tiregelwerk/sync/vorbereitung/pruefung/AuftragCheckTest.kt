package de.tiregelwerk.sync.vorbereitung.pruefung

import de.tiregelwerk.sync.ablauf.pruefung.CheckTestBase
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.file.NoSuchFileException
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class AuftragCheckTest : CheckTestBase() {
    private fun ok(
        mode: String = "korrektur",
        keywords: String = "[a, b, c]",
        ids: String = "[F-BSP-001]",
        hints: String = "[gemSpec_Beispiel]",
    ) = "mode: $mode\narea: Test\nkeywords: $keywords\nsourceHints: $hints\nids: $ids\n"

    private fun problemsFor(yaml: String): String {
        write("auftrag.yaml", yaml)
        return problems("discover")
    }

    private fun words(n: Int) = (1..n).joinToString(prefix = "[", postfix = "]") { "w$it" }

    @Test
    fun `passende Datei hat keine Meldung`() {
        assertEquals("", problemsFor(ok()))
        assertEquals("", problemsFor(ok("neu", ids = "[]", hints = "[gemSpec_Erfunden]")))
        assertEquals("", problemsFor(ok("spec", ids = "[]")))
    }

    @Test
    fun `mode fehlt oder ist unbekannt, Listenfelder sind keine Listen`() {
        val p = problemsFor("mode: beides\narea: x\nids: F-1\nkeywords: a\n")
        assertContains(p, "auftrag.yaml: mode muss neu, spec oder korrektur sein (ist: beides)")
        assertContains(p, "auftrag.yaml: ids muss eine Liste sein")
        assertContains(p, "auftrag.yaml: keywords muss eine Liste sein")
        assertContains(problemsFor("area: x\n"), "mode muss neu, spec oder korrektur sein (ist: null)")
    }

    @Test
    fun `area fehlt`() {
        assertContains(problemsFor(ok().replace("area: Test", "area: \"\"")), "area fehlt")
    }

    @Test
    fun `ids gibt es nur bei korrektur, und dort mindestens eine bekannte`() {
        assertContains(problemsFor(ok("spec", ids = "[F-BSP-001]")), "ids gibt es nur bei korrektur, der Modus ist spec")
        assertContains(problemsFor(ok(ids = "[]")), "korrektur braucht mindestens eine Kennung aus data/")
        assertContains(problemsFor(ok(ids = "[F-BSP-999]")), "Kennung F-BSP-999 gibt es in data/ nicht")
        assertContains(problemsFor(ok(ids = "[f-bsp-001]")), "Kennung f-bsp-001 gibt es in data/ nicht")
        assertEquals("", problemsFor(ok(ids = "[F-BSP-001, bsp-terminal, gemSpec_Beispiel]")))
    }

    @Test
    fun `die Quellen der Kennungen stehen in sourceHints`() {
        assertContains(problemsFor(ok(hints = "[]")), "sourceHints enthalten nicht die Quellen der Kennungen: [gemSpec_Beispiel]")
        assertContains(problemsFor(ok(ids = "[gemSpec_Beispiel]", hints = "[]")), "[gemSpec_Beispiel]")
    }

    @Test
    fun `keywords 3 bis 10, bei spec ohne Quelle keine`() {
        listOf(2, 11).forEach { assertContains(problemsFor(ok(keywords = words(it))), "keywords sind $it, erwartet 3 bis 10") }
        listOf(3, 10).forEach { assertEquals("", problemsFor(ok(keywords = words(it))), "$it") }
        assertContains(problemsFor(ok("spec", words(3), "[]", "[]")), "keywords müssen leer sein")
        assertEquals("", problemsFor(ok("spec", "[]", "[]", "[]")))
        assertContains(problemsFor(ok("spec", "[]", "[]", "[gemSpec_Beispiel]")), "keywords sind 0, erwartet 3 bis 10")
    }

    @Test
    fun `leere und nichttextuelle Einträge zählen nicht, Zahlen schon`() {
        assertContains(problemsFor(ok(keywords = "[\"\", a, b, \" \", {k: v}]")), "keywords sind 2, erwartet 3 bis 10")
        assertEquals("", problemsFor(ok(keywords = "[1, 2, 3]")))
    }

    @Test
    fun `bei spec und korrektur trifft jeder Dokumentname eine Quelle in data, unabhängig von der Schreibweise`() {
        val p = problemsFor(ok("spec", ids = "[]", hints = "[gemSpec_Beispiel, gemSpec_Erfunden]"))
        assertContains(p, "sourceHint gemSpec_Erfunden trifft keine Quelle in data/")
        assertFalse("gemSpec_Beispiel trifft" in p)
        assertEquals("", problemsFor(ok("spec", ids = "[]", hints = "[gemSpec_Beispiel, GEMSPEC_BEISPIEL, beispiel-spezifikation]")))
        assertContains(problemsFor(ok(hints = "[gemSpec_Beispiel, gemSpec_Erfunden]")), "sourceHint gemSpec_Erfunden trifft keine Quelle")
    }

    @Test
    fun `neu für eine Quelle, die es schon gibt, meint spec`() {
        val p = problemsFor(ok("neu", ids = "[]", hints = "[gemSpec_Beispiel, gemSpec_Erfunden]"))
        assertContains(p, "Die Quelle gemSpec_Beispiel ist schon in data/ (Version 1.0.0)")
        assertContains(p, "Meinst du spec?")
        assertFalse("gemSpec_Erfunden" in p)
    }

    @Test
    fun `ohne die Datei oder data ist das ein Dateifehler`() {
        rd.resolve("auftrag.yaml").toFile().delete()
        assertThrows<NoSuchFileException> { problems("discover") }
        write("auftrag.yaml", ok())
        root.resolve("data").toFile().deleteRecursively()
        assertThrows<NoSuchFileException> { problems("discover") }
    }
}
