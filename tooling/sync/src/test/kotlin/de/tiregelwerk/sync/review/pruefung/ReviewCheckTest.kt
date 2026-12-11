package de.tiregelwerk.sync.review.pruefung

import de.tiregelwerk.sync.ablauf.pruefung.CheckTestBase
import org.junit.jupiter.api.Test
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals

/** `check --step review`: die Antwort des `pruefer` gleicht mit `review-input.yaml` und `data/` ab. */
class ReviewCheckTest : CheckTestBase() {
    private val file = "data/model/components/a.yaml"

    /** Zeilen 11 und 12 entscheidet in diesen Tests das Werkzeug (`maschinell`), der `pruefer` beantwortet sie nicht. */
    private val decided = listOf(11, 12)

    private fun answers(overrides: Map<Int, String> = emptyMap()) =
        (1..14).filter { it !in decided }.joinToString(", ") { "$it: \"${overrides[it] ?: "ok"}\"" }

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
    fun prepare() {
        root.resolve(file).parent.createDirectories()
        root.resolve(file).writeText("id: a\n")
        input()
    }

    private fun input(
        head: String = "pr: 5\nart: spec\n",
        machine: String = "[{eintrag: $file, antworten: {\"11\": ok, \"12\": nicht betroffen}, befunde: []}]",
    ) = write("review-input.yaml", "${head}changed: [$file]\nmaschinell: $machine\n")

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
        answer("  - eintrag: $file\n    antworten: {${(1..13).filter { it !in decided }.joinToString(", ") { "$it: ok" }}}\n")
        assertEquals("review-answer.yaml: checkliste $file: Zeile 14 fehlt", check())
        answer("  - eintrag: data/x.yaml\n    antworten: {${answers()}}\n")
        assertEquals(
            "review-answer.yaml: checkliste data/x.yaml: ist keine geänderte Datei aus review-input.yaml\n" +
                "review-answer.yaml: checkliste data/x.yaml: Zeile 11 fehlt\n" +
                "review-answer.yaml: checkliste data/x.yaml: Zeile 12 fehlt\n" +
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

    private fun row(vararg overrides: Pair<Int, String>) = "  - eintrag: $file\n    antworten: {${answers(mapOf(*overrides))}}\n"

    @Test
    fun `Eingabe braucht pr und eine bekannte art`() {
        answer()
        input(head = "art: foo\n")
        assertEquals(
            "review-input.yaml: pr fehlt oder ist keine Zahl\nreview-input.yaml: art muss neu, spec, korrektur sein (ist: foo)",
            check(),
        )
    }

    @Test
    fun `Befund-Felder werden einzeln gemeldet`() {
        val one = row(1 to "befund B-01")

        fun failure(
            finding: String,
            message: String,
        ) {
            answer(one, "\n$finding")
            assertEquals("review-answer.yaml: Befund B-01: $message", check())
        }
        failure(finding().replace("schwere: mittel", "schwere: kritisch"), "schwere muss hoch, mittel oder niedrig sein")
        failure(finding().replace("status: offen", "status: erledigt"), "status muss offen sein")
        failure(finding().replace("nachweis: null", "nachweis: x"), "nachweis muss null sein")
        failure(finding().replace("regel: r, ", ""), "regel fehlt oder ist kein Text")
        answer(one, "\n" + finding(sicht = "foo"))
        assertContains(check(), "Befund B-01: sicht foo ist keine Sicht des pruefer")
        answer(row(1 to "befund B-1"), "\n" + finding(id = "B-1"))
        assertEquals(
            "review-answer.yaml: Befund B-1: id entspricht nicht B-[0-9]{2,3}\n" +
                "review-answer.yaml: checkliste $file: Zeile 1: befund B-1 ist weder ok, nicht betroffen noch befund B-nn\n" +
                "review-answer.yaml: Befund B-1 wird von keiner Checklistenzeile genannt",
            check(),
        )
    }

    @Test
    fun `doppelte Befund-ID und befunde als Nicht-Liste`() {
        answer(row(1 to "befund B-01"), "\n" + finding() + finding())
        assertEquals("review-answer.yaml: Befund B-01: doppelt", check())
        answer(findings = "ja\n")
        assertEquals("review-answer.yaml: Liste `befunde` fehlt (leer ist erlaubt: [])", check())
    }

    @Test
    fun `Strukturfehler der Checkliste`() {
        answer("  - antworten: {${answers()}}\n")
        assertEquals("review-answer.yaml: checkliste 1: eintrag fehlt\nreview-answer.yaml: checkliste ohne $file", check())
        answer(row() + row())
        assertEquals("review-answer.yaml: checkliste $file: doppelt", check())
        answer("  - eintrag: $file\n    antworten: [ok]\n")
        assertEquals("review-answer.yaml: checkliste $file: antworten fehlt", check())
        answer("")
        write("review-answer.yaml", "checkliste: []\nbefunde: []\n")
        assertEquals("review-answer.yaml: checkliste ohne $file", check())
    }

    @Test
    fun `Zeile ohne Text und Schlüssel mit führender Null`() {
        answer("  - eintrag: $file\n    antworten: {${answers().replace(", 2: \"ok\"", ", 2: [x]")}}\n")
        assertEquals("review-answer.yaml: checkliste $file: Zeile 2 ist kein Text (ok, nicht betroffen oder befund B-nn)", check())
        answer("  - eintrag: $file\n    antworten: {${answers()}, \"01\": ok}\n")
        assertEquals("review-answer.yaml: checkliste $file: Zeile 01 gibt es nicht (1 bis 14)", check())
    }

    @Test
    fun `ort nur mit regulärer Datei unter data`() {
        root.resolve("data/model").createDirectories()
        root.resolve("build.gradle.kts").writeText("")

        fun failure(
            ort: String,
            message: String,
        ) {
            answer(row(1 to "befund B-01"), "\n" + finding(ort = ort))
            assertEquals("review-answer.yaml: Befund B-01: $message", check(), ort)
        }
        failure("data/../build.gradle.kts:x", "ort muss mit einer Datei unter data/ beginnen (ist: data/../build.gradle.kts:x)")
        failure("/etc/passwd", "ort muss mit einer Datei unter data/ beginnen (ist: /etc/passwd)")
        failure("data/model:x", "ort data/model gibt es nicht")
    }

    private val at = "review-input.yaml: maschinell $file"

    @Test
    fun `maschinell fehlt oder ist keine Liste`() {
        write("review-input.yaml", "pr: 5\nart: spec\nchanged: [$file]\n")
        answer("  - eintrag: $file\n    antworten: {${(1..14).joinToString(", ") { "$it: ok" }}}\n")
        assertEquals("review-input.yaml: Liste `maschinell` fehlt (agent-input erneut ausführen)", check())
    }

    @Test
    fun `maschinell nennt jede geänderte Datei genau einmal`() {
        answer()
        val entry = "{eintrag: $file, antworten: {\"11\": ok, \"12\": ok}, befunde: []}"
        input(machine = "[$entry, $entry, {antworten: {}}, {eintrag: data/x.yaml, antworten: {}}]")
        assertEquals(
            "review-input.yaml: maschinell $file: doppelt\nreview-input.yaml: maschinell 3: eintrag fehlt\n" +
                "review-input.yaml: maschinell data/x.yaml: ist keine geänderte Datei",
            check(),
        )
        input(machine = "[]")
        assertEquals(
            "review-input.yaml: maschinell ohne $file\nreview-answer.yaml: checkliste $file: Zeile 11 fehlt\n" +
                "review-answer.yaml: checkliste $file: Zeile 12 fehlt",
            check(),
        )
    }

    @Test
    fun `maschinell erlaubt nur die Zeilen 10 bis 12 mit ok, nicht betroffen oder befund`() {
        answer()
        input(machine = "[{eintrag: $file, antworten: {\"11\": ok, \"12\": nicht betroffen, \"5\": ok, x: ok, \"10\": vielleicht}}]")
        assertEquals(
            "$at: Zeile 5 entscheidet das Werkzeug nicht (10 bis 12)\n$at: Zeile x entscheidet das Werkzeug nicht (10 bis 12)\n" +
                "$at: Zeile 10: vielleicht ist weder ok, nicht betroffen noch befund\n" +
                "review-answer.yaml: checkliste $file: Zeile 5 entscheidet das Werkzeug (review-input.yaml), nicht beantworten\n" +
                "review-answer.yaml: checkliste $file: Zeile 10 entscheidet das Werkzeug (review-input.yaml), nicht beantworten",
            check(),
        )
    }

    @Test
    fun `der pruefer beantwortet eine vom Werkzeug entschiedene Zeile nicht`() {
        answer("  - eintrag: $file\n    antworten: {${answers()}, 11: ok}\n")
        assertEquals(
            "review-answer.yaml: checkliste $file: Zeile 11 entscheidet das Werkzeug (review-input.yaml), nicht beantworten",
            check(),
        )
    }

    @Test
    fun `ist Zeile 10 offen, beantwortet sie der pruefer, sonst fehlt sie`() {
        input(machine = "[{eintrag: $file, antworten: {\"11\": ok, \"12\": ok}, befunde: []}]")
        answer("  - eintrag: $file\n    antworten: {${(1..9).joinToString(", ") { "$it: ok" }}, 13: ok, 14: ok}\n")
        assertEquals("review-answer.yaml: checkliste $file: Zeile 10 fehlt", check())
        input(
            machine =
                "[{eintrag: $file, antworten: {\"10\": befund, \"11\": ok, \"12\": ok}, " +
                    "befunde: [{zeile: 10, ort: \"$file:a\", befund: b, fix: f}]}]",
        )
        assertEquals("", check())
    }

    @Test
    fun `Befunde des Werkzeugs gehören zu einer Zeile mit befund und haben Ort, Text und Fix`() {
        answer("  - eintrag: $file\n    antworten: {${(1..9).joinToString(", ") { "$it: ok" }}, 13: ok, 14: ok}\n")

        fun machine(
            rows: String,
            findings: String,
        ) = input(machine = "[{eintrag: $file, antworten: {$rows}, befunde: [$findings]}]")
        machine("\"10\": befund, \"11\": ok, \"12\": ok", "")
        assertEquals("$at: Zeile 10 ist befund, aber ohne Befund", check())
        machine(
            "\"10\": ok, \"11\": ok, \"12\": ok",
            "{zeile: 10, ort: \"$file:a\", befund: b, fix: f}, {ort: \"$file:a\", befund: b, fix: f}",
        )
        assertContains(check(), "$at: Befund ohne Zeile mit befund (zeile: 10)")
        assertContains(check(), "$at: Befund ohne Zeile mit befund (zeile: null)")
        machine("\"10\": befund, \"11\": ok, \"12\": ok", "{zeile: 10, ort: \"$file:a\"}")
        assertEquals("$at: Befund befund fehlt oder ist kein Text\n$at: Befund fix fehlt oder ist kein Text", check())
        machine("\"10\": befund, \"11\": ok, \"12\": ok", "{zeile: 10, befund: b, fix: f}")
        assertEquals("$at: Befund ort fehlt oder ist kein Text", check())
        machine("\"10\": befund, \"11\": ok, \"12\": ok", "{zeile: 10, ort: \"data/nix.yaml:a\", befund: b, fix: f}")
        assertEquals("$at: Befund: ort data/nix.yaml gibt es nicht", check())
    }

    @Test
    fun `fehlende Eingabedatei wirft`() {
        answer()
        rd.resolve("review-input.yaml").toFile().delete()
        org.junit.jupiter.api
            .assertThrows<java.nio.file.NoSuchFileException> { check() }
    }
}
