package de.tiregelwerk.sync.review.umsetzung

import de.tiregelwerk.sync.ablauf.pruefung.CheckTestBase
import de.tiregelwerk.sync.ablauf.umsetzung.Agent
import de.tiregelwerk.sync.ablauf.umsetzung.AgentInput
import de.tiregelwerk.sync.gemeinsam.umsetzung.ProcResult
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** `agent-input --agent pruefer` und `review-list`. */
class ReviewListTest : CheckTestBase() {
    private val file = "data/model/components/a.yaml"

    private fun git(out: String) = Runner { _, cmd -> ProcResult(0, out, "").also { assertEquals(listOf("git", "diff"), cmd.take(2)) } }

    private fun auftrag(mode: String = "spec") = write("auftrag.yaml", "mode: $mode\narea: Test\nkeywords: [a, b, c]\n")

    private fun state(pr: String = ",\"pr\":\"https://github.com/o/r/pull/7\"") =
        write("state.json", "{\"runId\":\"r1\",\"steps\":[],\"status\":\"running\"$pr}")

    @Test
    fun `agent-input schreibt PR, Art und geänderte Dateien`() {
        auftrag()
        state()
        val prompt = AgentInput.run(root, "r1", Agent.PRUEFER, runner = git("data/b.yaml\n$file\n"))
        assertContains(prompt, "Eingabe: ${root.toAbsolutePath().resolve("runs/r1/review-input.yaml")}")
        assertEquals("pr: 7\nart: spec\nchanged:\n- data/b.yaml\n- $file\n", rd.resolve("review-input.yaml").readText())
    }

    @Test
    fun `agent-input ohne PR, ohne Änderung oder ohne Auftrag ist ein Fehler`() {
        auftrag()
        state(pr = "")
        val noPr = assertThrows<IllegalArgumentException> { AgentInput.run(root, "r1", Agent.PRUEFER, runner = git("$file\n")) }
        assertEquals("state.json: pr fehlt (Schritt pr zuerst, dann review)", noPr.message)
        state()
        val none = assertThrows<IllegalArgumentException> { AgentInput.run(root, "r1", Agent.PRUEFER, runner = git("")) }
        assertContains(none.message!!, "kein geänderter Eintrag in data/")
        rd.resolve("auftrag.yaml").toFile().delete()
        assertThrows<Exception> { AgentInput.run(root, "r1", Agent.PRUEFER, runner = git("$file\n")) }
    }

    @Test
    fun `review-list leitet Sichten ab und legt die Kopie an`() {
        root.resolve(file).parent.createDirectories()
        root.resolve(file).writeText("id: a\n")
        write("review-input.yaml", "pr: 7\nart: spec\nchanged: [$file]\n")
        val rows =
            (1..14).joinToString(", ") {
                "$it: ${if (it == 3) {
                    "befund B-01"
                } else if (it in 8..9) {
                    "nicht betroffen"
                } else {
                    "ok"
                }}"
            }
        write(
            "review-answer.yaml",
            "checkliste:\n  - eintrag: $file\n    antworten: {$rows}\nbefunde:\n" +
                "  - {id: B-01, sicht: belege, schwere: hoch, ort: \"$file:summary\", regel: r, befund: b, fix: f, status: offen, nachweis: null}\n",
        )
        val r = ReviewList.list(root, "r1")
        assertEquals(1, r.findings)
        val list = root.resolve("review/7.yaml").readText()
        assertContains(list, "pr: 7\ntyp: daten\nart: spec\n")
        assertContains(list, "sicht: vollstaendigkeit\n  ergebnis: nicht-betroffen\n  grund:")
        assertContains(list, "sicht: belege\n  ergebnis: geprueft")
        assertContains(list, "status: offen\n  nachweis: null")
        assertEquals(list, rd.resolve("review-stand.yaml").readText())
    }

    @Test
    fun `review-list schreibt nichts, wenn die Antwort ungültig ist`() {
        root.resolve(file).parent.createDirectories()
        write("review-input.yaml", "pr: 7\nart: spec\nchanged: [$file]\n")
        write("review-answer.yaml", "checkliste: []\nbefunde: []\n")
        assertThrows<IllegalArgumentException> { ReviewList.list(root, "r1") }
        assertFalse(root.resolve("review").exists())
    }
}
