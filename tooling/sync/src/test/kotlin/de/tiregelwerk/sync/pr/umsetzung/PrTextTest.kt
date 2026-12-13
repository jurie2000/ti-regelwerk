package de.tiregelwerk.sync.pr.umsetzung

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `pr-text`: PR-Text nach dem `fix` aus aktuellem `proposal.md`, Review-Zahlen und Prüfbericht. */
class PrTextTest {
    @TempDir
    lateinit var root: Path

    private val dir get() = root.resolve("runs/r1")

    private fun put(
        name: String,
        text: String,
    ) = root.resolve(name).also { it.parent.createDirectories() }.writeText(text)

    private fun setup(
        findings: String = "  - {id: B-01, schwere: hoch, status: behoben}\n  - {id: B-02, schwere: niedrig, status: widerlegt}\n",
        prNumber: Int = 5,
    ) {
        put("runs/r1/proposal.md", "## Fakten\n\n132 Fakten.\n")
        put("runs/r1/pr-body.md", "## Fakten\n\n134 Fakten.\n\n---\n\n## Prüfbericht\n\nBericht zu 132 Kandidaten.\n")
        put("runs/r1/state.json", """{"pr": "https://github.com/o/r/pull/5"}""")
        put("review/5.yaml", "pr: $prNumber\nbefunde:\n$findings")
        put(
            "runs/r1/review-answer.yaml",
            "checkliste:\n" +
                "  - {eintrag: a, antworten: {1: ok, 2: ok, 3: befund B-01, 4: ok, 5: ok, 6: ok, 7: ok, 8: nicht betroffen, 9: ok, " +
                "10: ok, 11: nicht betroffen, 12: nicht betroffen, 13: ok, 14: ok}}\n" +
                "  - {eintrag: b, antworten: {1: ok, 2: ok, 3: ok, 4: ok, 5: ok, 6: ok, 7: ok, 8: ok, 9: ok, " +
                "10: ok, 11: ok, 12: ok, 13: ok, 14: ok}}\n" +
                "befunde: []\n",
        )
    }

    @Test
    fun `der Text nimmt das aktuelle proposal, die Review-Zahlen und den Prüfbericht aus pr-body`() {
        setup()
        val file = PrText.run(root, "r1")
        assertEquals(dir.resolve("abnahme/pr-text.md"), file)
        val text = file.readText()
        assertTrue(text.startsWith("## Fakten\n\n132 Fakten.\n"), "aktuelles proposal.md, nicht der alte Text aus pr-body.md")
        assertFalse("134 Fakten" in text)
        assertContains(text, "- belege: ok 5, befund 1, nicht betroffen 0")
        assertContains(text, "- einheitlichkeit: ok 8, befund 0, nicht betroffen 0")
        assertContains(text, "- vollstaendigkeit: ok 3, befund 0, nicht betroffen 1")
        assertContains(text, "- aenderungsart: ok 4, befund 0, nicht betroffen 2")
        assertContains(text, "- llm: ok 4, befund 0, nicht betroffen 0")
        assertContains(text, "2 Befunde: 1 hoch, 0 mittel, 1 niedrig. Status: 1 behoben, 1 widerlegt, 0 offen.")
        assertTrue(text.trimEnd().endsWith("Bericht zu 132 Kandidaten."))
    }

    @Test
    fun `ohne Befunde steht Keine Befunde`() {
        setup(findings = "  []\n")
        assertContains(PrText.run(root, "r1").readText(), "Keine Befunde.")
    }

    @Test
    fun `fehlende Dateien, falscher Prüfbericht, falsche Liste und zu langer Text brechen ab`() {
        setup()
        put("runs/r1/pr-body.md", "## Fakten\n\nohne Bericht\n")
        assertContains(assertThrows<IllegalArgumentException> { PrText.run(root, "r1") }.message!!, "keinen Prüfbericht")
        setup(prNumber = 6)
        assertContains(assertThrows<IllegalArgumentException> { PrText.run(root, "r1") }.message!!, "falsche Liste")
        setup()
        root.resolve("runs/r1/review-answer.yaml").toFile().delete()
        assertContains(assertThrows<IllegalArgumentException> { PrText.run(root, "r1") }.message!!, "review-answer.yaml fehlt")
        setup()
        put("runs/r1/proposal.md", "x".repeat(Pr.MAX_BODY))
        assertContains(assertThrows<IllegalArgumentException> { PrText.run(root, "r1") }.message!!, "PR-Text zu lang")
    }
}
