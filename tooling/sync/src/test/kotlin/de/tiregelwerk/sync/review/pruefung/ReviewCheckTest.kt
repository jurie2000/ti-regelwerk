package de.tiregelwerk.sync.review.pruefung

import de.tiregelwerk.sync.ablauf.pruefung.CheckTestBase
import org.junit.jupiter.api.Test
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals

/** `check --step review`: die Antwort des `pruefer` gleicht mit `review-input.yaml` und `data/` ab. */
class ReviewCheckTest : CheckTestBase() {
    private val file = "data/model/components/a.yaml"

    private fun answers(overrides: Map<Int, String> = emptyMap()) = (1..14).joinToString(", ") { "$it: \"${overrides[it] ?: "ok"}\"" }

    private fun finding(
        id: String = "B-01",
        sicht: String = "belege",
        ort: String = "$file:summary",
        fix: String = "Ersetzen.",
    ) = "  - {id: $id, sicht: $sicht, schwere: mittel, ort: \"$ort\", regel: r, befund: b, fix: \"$fix\", status: offen, nachweis: null}\n"

    private fun answer(
        entries: String = "  - eintrag: $file\n    antworten: {${answers()}}\n",
        findings: String = "[]\n",
    ) = write("review-answer.yaml", "checkliste:\n$entries" + "befunde: $findings")

    private fun check() = problems("review")

    @org.junit.jupiter.api.BeforeEach
    fun input() {
        root.resolve(file).parent.createDirectories()
        root.resolve(file).writeText("id: a\n")
        write("review-input.yaml", "pr: 5\nart: spec\nchanged: [$file]\n")
    }

    @Test
    fun `vollständige Antwort ohne Befunde ist gültig`() {
        answer()
        assertEquals("", check())
    }

    @Test
    fun `Befund mit passender Zeile ist gültig`() {
        answer("  - eintrag: $file\n    antworten: {${answers(mapOf(3 to "befund B-01"))}}\n", "\n" + finding())
        assertEquals("", check())
    }

    @Test
    fun `fehlende Zeile und fehlender Eintrag werden gemeldet`() {
        answer("  - eintrag: $file\n    antworten: {${(1..13).joinToString(", ") { "$it: ok" }}}\n")
        assertEquals("review-answer.yaml: checkliste $file: Zeile 14 fehlt", check())
        answer("  - eintrag: data/x.yaml\n    antworten: {${answers()}}\n")
        assertEquals(
            "review-answer.yaml: checkliste data/x.yaml: ist keine geänderte Datei aus review-input.yaml\n" +
                "review-answer.yaml: checkliste ohne $file",
            check(),
        )
    }

    @Test
    fun `Befund ohne Zeile, Zeile ohne Befund und falsche Sicht`() {
        answer(findings = "\n" + finding())
        assertEquals("review-answer.yaml: Befund B-01 wird von keiner Checklistenzeile genannt", check())
        answer("  - eintrag: $file\n    antworten: {${answers(mapOf(3 to "befund B-02"))}}\n")
        assertEquals("review-answer.yaml: checkliste $file: Zeile 3 nennt B-02, der Befund fehlt in `befunde`", check())
        answer("  - eintrag: $file\n    antworten: {${answers(mapOf(5 to "befund B-01"))}}\n", "\n" + finding())
        assertEquals(
            "review-answer.yaml: checkliste $file: Zeile 5 nennt B-01, dessen sicht ist nicht einheitlichkeit\n" +
                "review-answer.yaml: Befund B-01 wird von keiner Checklistenzeile genannt",
            check(),
        )
    }

    @Test
    fun `Befund braucht Fix, vorhandene Datei in data und keine Zeilennummer`() {
        val row = "  - eintrag: $file\n    antworten: {${answers(mapOf(1 to "befund B-01"))}}\n"
        answer(row, "\n" + finding(fix = " "))
        assertEquals("review-answer.yaml: Befund B-01: fix fehlt oder ist kein Text", check())
        answer(row, "\n" + finding(ort = "data/nix.yaml:summary"))
        assertEquals("review-answer.yaml: Befund B-01: ort data/nix.yaml gibt es nicht", check())
        answer(row, "\n" + finding(ort = "$file:12"))
        assertEquals("review-answer.yaml: Befund B-01: ort nennt eine Zeilennummer, stattdessen das Feld oder die ID", check())
        answer(row, "\n" + finding(ort = "../x.yaml"))
        assertEquals("review-answer.yaml: Befund B-01: ort muss mit einer Datei unter data/ beginnen (ist: ../x.yaml)", check())
    }

    @Test
    fun `unbekannte Zeile und unzulässiger Wert`() {
        answer("  - eintrag: $file\n    antworten: {${answers(mapOf(2 to "vielleicht"))}, 15: ok}\n")
        assertEquals(
            "review-answer.yaml: checkliste $file: Zeile 15 gibt es nicht (1 bis 14)\n" +
                "review-answer.yaml: checkliste $file: Zeile 2: vielleicht ist weder ok, nicht betroffen noch befund B-nn",
            check(),
        )
    }

    @Test
    fun `fehlende Listen`() {
        write("review-answer.yaml", "x: 1\n")
        assertEquals(
            "review-answer.yaml: Liste `befunde` fehlt (leer ist erlaubt: [])\nreview-answer.yaml: Liste `checkliste` fehlt",
            check(),
        )
    }
}
