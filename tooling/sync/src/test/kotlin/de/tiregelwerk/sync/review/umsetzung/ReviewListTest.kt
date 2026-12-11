package de.tiregelwerk.sync.review.umsetzung

import de.tiregelwerk.sync.ablauf.pruefung.CheckTestBase
import de.tiregelwerk.sync.ablauf.umsetzung.Agent
import de.tiregelwerk.sync.ablauf.umsetzung.AgentInput
import de.tiregelwerk.sync.gemeinsam.umsetzung.ProcResult
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.validate.Review
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `agent-input --agent pruefer` und `review-list`. */
class ReviewListTest : CheckTestBase() {
    private val file = "data/model/components/a.yaml"
    private val sha = "a".repeat(40)
    private val calls = mutableListOf<List<String>>()

    /** `changed` ist die Liste der geänderten Dateien; jede ist neu gegenüber der Basis und hat den Eintrag `a` vom Typ spec. */
    private fun git(
        changed: String,
        exit: Int = 0,
        head: String = sha,
    ) = Runner { _, cmd ->
        calls += cmd
        val text =
            when {
                "--name-only" in cmd -> changed
                "merge-base" in cmd -> "mb\n"
                "rev-parse" in cmd -> "$head\n"
                "--name-status" in cmd -> changed.lines().filter { it.isNotBlank() }.joinToString("\n") { "A\t$it" }
                "show" in cmd -> "id: a\nlastChange: {type: spec}\n"
                else -> ""
            }
        ProcResult(exit, text, if (exit == 0) "" else "fatal: bad revision")
    }

    private fun entry(path: String) =
        root.resolve(path).also { it.parent.createDirectories() }.writeText("id: a\nlastChange: {type: spec}\n")

    private fun auftrag(mode: String = "spec") = write("auftrag.yaml", "mode: $mode\narea: Test\nkeywords: [a, b, c]\n")

    private fun state(pr: String = ",\"pr\":\"https://github.com/o/r/pull/7\"") =
        write("state.json", "{\"runId\":\"r1\",\"steps\":[],\"status\":\"running\"$pr}")

    private fun input(runner: Runner) = AgentInput.run(root, "r1", Agent.PRUEFER, runner = runner)

    private fun inputFails(
        runner: Runner,
        message: String,
    ) {
        // Die Basis legt eine gültige Eingabe an; hier soll der Fehler zeigen, dass keine entsteht.
        rd.resolve("review-input.yaml").toFile().delete()
        assertContains(assertThrows<IllegalArgumentException> { input(runner) }.message!!, message)
        assertFalse(rd.resolve("review-input.yaml").exists())
    }

    @Test
    fun `agent-input schreibt PR, Art, geänderte Dateien und den Maschinenteil`() {
        auftrag()
        state()
        entry("data/b.yaml")
        entry(file)
        val prompt = input(git("data/b.yaml\n$file\n"))
        assertContains(prompt, "Eingabe: ${root.toAbsolutePath().resolve("runs/r1/review-input.yaml")}")
        val tree = RunFiles.yaml.readTree(rd.resolve("review-input.yaml").toFile())
        assertEquals(7, tree["pr"].asInt())
        assertEquals("spec", tree["art"].asText())
        assertEquals(listOf("data/b.yaml", file), tree["changed"].map { it.asText() })
        // Jede Datei ist hier neu gegenüber der Basis: Zeile 10 ohne Aussage, 11 und 12 nicht zu vergleichen; data/b.yaml ist kein Eintrag.
        assertEquals(listOf("data/b.yaml", file), tree["maschinell"].map { it["eintrag"].asText() })
        assertEquals(0, tree["maschinell"][0]["antworten"].size())
        assertEquals("nicht betroffen", tree["maschinell"][1]["antworten"]["11"].asText())
        val plain = listOf("git", "-c", "core.quotePath=false")
        assertEquals(
            plain + listOf("diff", "--name-only", "--no-renames", "--diff-filter=d", "origin/main...HEAD", "--", "data/"),
            calls.first(),
        )
        assertEquals(listOf("git", "merge-base", "origin/main", "HEAD"), calls[1])
        assertEquals(plain + listOf("diff", "--name-status", "--no-renames", "origin/main...HEAD", "--", "data/", "archive/"), calls[2])
    }

    @Test
    fun `agent-input nimmt eine andere Basis und lehnt Schalter, Bereiche und andere Agents ab`() {
        auftrag()
        state()
        entry(file)
        AgentInput.run(root, "r1", Agent.PRUEFER, runner = git("$file\n"), base = "origin/dev")
        assertEquals("origin/dev...HEAD", calls.first()[7])
        assertEquals(listOf("origin/dev", "HEAD"), calls[1].drop(2))
        val before = calls.size
        listOf("--output=x", "a..b", "-x", "").forEach { base ->
            val e =
                assertThrows<IllegalArgumentException> { AgentInput.run(root, "r1", Agent.PRUEFER, runner = git("$file\n"), base = base) }
            assertContains(e.message!!, "--base ist kein einfacher Git-Ref")
        }
        assertEquals(before, calls.size, "ein ungültiger Ref erreicht git nicht")
        val other = assertThrows<IllegalArgumentException> { AgentInput.run(root, "r1", Agent.EXTRACTOR, base = "origin/dev") }
        assertEquals("--base gilt nur für pruefer und abnahme", other.message)
    }

    @Test
    fun `agent-input ohne PR, ohne Änderung, mit Git-Fehler oder ohne Auftrag ist ein Fehler`() {
        auftrag()
        state(pr = "")
        inputFails(git("$file\n"), "state.json: pr fehlt (Schritt pr zuerst, dann review)")
        state()
        inputFails(git(""), "kein geänderter Eintrag in data/")
        inputFails(git("", exit = 128), "agent-input: git -c core.quotePath=false diff")
        rd.resolve("auftrag.yaml").toFile().delete()
        assertThrows<Exception> { input(git("$file\n")) }
    }

    @Test
    fun `agent-input erkennt fehlende, kaputte und fremde state-json`() {
        auftrag()
        inputFails(git("$file\n"), "state.json fehlt")
        write("state.json", "{kaputt")
        inputFails(git("$file\n"), "state.json")
        state(pr = ",\"pr\":\"https://github.com/o/r/issues/7\"")
        inputFails(git("$file\n"), "pr fehlt")
        state(pr = ",\"pr\":\"https://github.com/o/r/pull/7/files\"")
        inputFails(git("$file\n"), "pr fehlt")
    }

    private fun prepare(
        entries: List<String> = listOf(file),
        rows: Map<Int, String> = emptyMap(),
        findings: String = "[]\n",
        pr: Int = 7,
        machine: Map<Int, String> = mapOf(11 to "nicht betroffen", 12 to "nicht betroffen"),
        machineFindings: String = "[]",
    ) {
        state()
        entries.forEach { root.resolve(it).also { f -> f.parent.createDirectories() }.writeText("id: a\n") }
        val decided = machine.entries.joinToString(", ") { "\"${it.key}\": ${it.value}" }
        write(
            "review-input.yaml",
            "pr: $pr\nart: spec\nchanged: [${entries.joinToString()}]\nmaschinell:\n" +
                entries.joinToString("") { "  - {eintrag: $it, antworten: {$decided}, befunde: $machineFindings}\n" },
        )
        val answers = (1..14).joinToString(", ") { "$it: ${rows[it] ?: "ok"}" }
        write(
            "review-answer.yaml",
            "checkliste:\n" + entries.joinToString("") { "  - eintrag: $it\n    antworten: {$answers}\n" } + "befunde: $findings",
        )
    }

    private val oneFinding =
        "\n  - {id: B-01, sicht: belege, schwere: hoch, ort: \"$file:summary\", regel: r, befund: b, fix: f, status: offen, nachweis: null}\n"

    private fun reviewCheck() = Review.check(root, Path.of("../../schema")).map { it.toString() }

    @Test
    fun `review-list erzeugt eine schemagültige Liste mit abgeleiteten Sichten und die Kopie`() {
        prepare(rows = mapOf(3 to "befund B-01") + (8..9).associateWith { "nicht betroffen" }, findings = oneFinding)
        val r = ReviewList.list(root, "r1", git("$sha\n"))
        assertEquals(1, r.findings)
        val tree = RunFiles.yaml.readTree(root.resolve("review/7.yaml").toFile())
        assertEquals("daten", tree["typ"].asText())
        assertEquals("spec", tree["art"].asText())
        assertEquals(
            listOf("geprueft", "geprueft", "nicht-betroffen", "geprueft", "geprueft"),
            tree["sichten"].map { it["ergebnis"].asText() },
        )
        assertEquals(ReviewList.NOT_AFFECTED, tree["sichten"][2]["grund"].asText())
        val finding = tree["befunde"].single()
        assertEquals(
            listOf("id", "sicht", "schwere", "ort", "regel", "befund", "fix", "status", "nachweis"),
            finding.fieldNames().asSequence().toList(),
        )
        assertEquals("$file:summary", finding["ort"].asText())
        assertContains(root.resolve("review/7.yaml").readText(), "nachweis: null")
        assertEquals(root.resolve("review/7.yaml").readText(), rd.resolve("review-stand.yaml").readText())
        assertEquals("$sha\n", rd.resolve("review-commit.txt").readText())
        assertEquals(listOf(listOf("git", "rev-parse", "HEAD")), calls.filter { "rev-parse" in it })
        assertEquals(emptyList(), reviewCheck())
    }

    @Test
    fun `review-list nimmt 64 Hexzeichen, aber nichts anderes als Commit`() {
        prepare()
        val long = "e".repeat(64)
        ReviewList.list(root, "r1", git("", head = long))
        assertEquals("$long\n", rd.resolve("review-commit.txt").readText())
        listOf("", "main", "--output=x", "a".repeat(41), "A".repeat(40), "$sha\n$sha").forEach { bad ->
            root.resolve("review").toFile().deleteRecursively()
            rd.resolve("review-stand.yaml").toFile().delete()
            rd.resolve("review-commit.txt").toFile().delete()
            val e = assertThrows<IllegalArgumentException> { ReviewList.list(root, "r1", git("", head = bad)) }
            assertContains(e.message!!, "review-list: git rev-parse HEAD in")
            assertContains(e.message!!, "lieferte keinen Commit-Hash")
            assertFalse(root.resolve("review").exists())
            assertFalse(rd.resolve("review-stand.yaml").exists())
            assertFalse(rd.resolve("review-commit.txt").exists())
        }
    }

    @Test
    fun `review-commit steht schon, wenn das Schreiben der Liste scheitert, und die Sperre bleibt offen`() {
        prepare()
        // `review` ist eine Datei: das Verzeichnis der Liste lässt sich nicht anlegen.
        root.resolve("review").writeText("")
        assertThrows<java.io.IOException> { ReviewList.list(root, "r1", git("")) }
        assertEquals("$sha\n", rd.resolve("review-commit.txt").readText())
        assertFalse(rd.resolve("review-stand.yaml").exists())
        root.resolve("review").toFile().delete()
        ReviewList.list(root, "r1", git(""))
        assertTrue(root.resolve("review/7.yaml").exists())
    }

    @Test
    fun `review-list schreibt nichts, wenn git den Commit nicht liefert`() {
        prepare()
        val e = assertThrows<IllegalArgumentException> { ReviewList.list(root, "r1", git("", exit = 128)) }
        assertContains(e.message!!, "review-list: git rev-parse HEAD")
        assertFalse(root.resolve("review").exists())
        assertFalse(rd.resolve("review-stand.yaml").exists())
        assertFalse(rd.resolve("review-commit.txt").exists())
    }

    @Test
    fun `ohne Befunde ist die Liste leer und gültig, eine Sicht gilt als geprüft, wenn ein Eintrag sie berührt`() {
        val other = "data/model/components/b.yaml"
        prepare(entries = listOf(file, other))
        // Erster Eintrag: Zeilen 8 und 9 nicht betroffen; der zweite beantwortet sie mit ok, die Sicht gilt als geprüft.
        val partly = (1..14).joinToString(", ") { "$it: ${if (it in 8..9) "nicht betroffen" else "ok"}" }
        val all = (1..14).joinToString(", ") { "$it: ok" }
        write(
            "review-answer.yaml",
            "checkliste:\n  - eintrag: $file\n    antworten: {$partly}\n  - eintrag: $other\n    antworten: {$all}\nbefunde: []\n",
        )
        ReviewList.list(root, "r1", git("$sha\n"))
        val tree = RunFiles.yaml.readTree(root.resolve("review/7.yaml").toFile())
        assertEquals(0, tree["befunde"].size())
        assertEquals(setOf("geprueft"), tree["sichten"].map { it["ergebnis"].asText() }.toSet())
        assertEquals(emptyList(), reviewCheck())
    }

    @Test
    fun `Befunde des Werkzeugs bekommen die nächsten IDs und die Zeilen des Werkzeugs zählen für die Sicht`() {
        val finding = "[{zeile: 10, ort: \"$file:a\", befund: Der Typ passt nicht., fix: Typ setzen.}]"
        prepare(
            rows = mapOf(3 to "befund B-07") + (8..9).associateWith { "nicht betroffen" },
            findings = oneFinding.replace("B-01", "B-07"),
            machine = mapOf(10 to "befund", 11 to "ok", 12 to "nicht betroffen"),
            machineFindings = finding,
        )
        assertEquals(2, ReviewList.list(root, "r1", git("")).findings)
        val tree = RunFiles.yaml.readTree(root.resolve("review/7.yaml").toFile())
        val machine = tree["befunde"][1]
        assertEquals(listOf("B-07", "B-08"), tree["befunde"].map { it["id"].asText() })
        assertEquals(
            listOf("aenderungsart", "hoch", "$file:a", "CLAUDE.md", "Der Typ passt nicht.", "Typ setzen.", "offen"),
            listOf("sicht", "schwere", "ort", "regel", "befund", "fix", "status").map { machine[it].asText() },
        )
        assertEquals(true, machine["nachweis"].isNull)
        assertEquals(emptyList(), reviewCheck())
    }

    @Test
    fun `eine Sicht ist geprüft, wenn nur die Vorabprüfung eine ihrer Zeilen mit ok beantwortet`() {
        val notAffected = (10..12).associateWith { "nicht betroffen" }
        prepare(rows = notAffected, machine = mapOf(11 to "ok", 12 to "nicht betroffen"))
        ReviewList.list(root, "r1", git(""))
        val tree = RunFiles.yaml.readTree(root.resolve("review/7.yaml").toFile())
        assertEquals("geprueft", tree["sichten"].single { it["sicht"].asText() == "aenderungsart" }["ergebnis"].asText())
        prepare(rows = notAffected, machine = mapOf(11 to "nicht betroffen", 12 to "nicht betroffen"))
        root.resolve("review").toFile().deleteRecursively()
        rd.resolve("review-stand.yaml").toFile().delete()
        ReviewList.list(root, "r1", git(""))
        val again = RunFiles.yaml.readTree(root.resolve("review/7.yaml").toFile())
        assertEquals("nicht-betroffen", again["sichten"].single { it["sicht"].asText() == "aenderungsart" }["ergebnis"].asText())
    }

    private fun machineFinding(
        row: Int,
        ort: String,
    ) = "{zeile: $row, ort: \"$ort\", befund: Befund $row., fix: Fix $row.}"

    @Test
    fun `Befunde des Werkzeugs über mehrere Dateien beginnen ohne Befunde des pruefer bei B-01, Schwere und Regel je Zeile`() {
        val other = "data/model/components/b.yaml"
        prepare(entries = listOf(file, other))
        write(
            "review-input.yaml",
            "pr: 7\nart: korrektur\nchanged: [$file, $other]\nmaschinell:\n" +
                "  - {eintrag: $file, antworten: {\"10\": befund, \"11\": befund}, befunde: [${machineFinding(
                    10,
                    file,
                )}, ${machineFinding(11, file)}]}\n" +
                "  - {eintrag: $other, antworten: {\"12\": befund}, befunde: [${machineFinding(12, other)}]}\n",
        )
        assertEquals(3, ReviewList.list(root, "r1", git("")).findings)
        val list = RunFiles.yaml.readTree(root.resolve("review/7.yaml").toFile())["befunde"]
        assertEquals(listOf("B-01", "B-02", "B-03"), list.map { it["id"].asText() })
        assertEquals(listOf("hoch", "mittel", "hoch"), list.map { it["schwere"].asText() })
        assertEquals(listOf("CLAUDE.md", "rules/daten.md#previous", "CLAUDE.md"), list.map { it["regel"].asText() })
        assertEquals(listOf(file, file, other), list.map { it["ort"].asText() })
        assertEquals(listOf("Befund 10.", "Befund 11.", "Befund 12."), list.map { it["befund"].asText() })
        assertEquals(setOf("aenderungsart"), list.map { it["sicht"].asText() }.toSet())
        assertEquals(emptyList(), reviewCheck())
    }

    @Test
    fun `die ID des Werkzeugs folgt der höchsten ID des pruefer, auch bei einer Lücke`() {
        val gap = "\n" + listOf("B-05", "B-01").joinToString("") { oneFinding.trim().replace("B-01", it).let { l -> "  $l\n" } }
        prepare(
            rows = mapOf(3 to "befund B-05", 1 to "befund B-01"),
            findings = gap,
            machine = mapOf(10 to "befund", 11 to "nicht betroffen", 12 to "nicht betroffen"),
            machineFindings = "[${machineFinding(10, file)}]",
        )
        ReviewList.list(root, "r1", git(""))
        val list = RunFiles.yaml.readTree(root.resolve("review/7.yaml").toFile())["befunde"]
        assertEquals(listOf("B-05", "B-01", "B-06"), list.map { it["id"].asText() })
    }

    @Test
    fun `review-list bricht ohne maschinell mit der Meldung von check ab`() {
        prepare()
        write("review-input.yaml", "pr: 7\nart: spec\nchanged: [$file]\n")
        val e = assertThrows<IllegalArgumentException> { ReviewList.list(root, "r1", git("")) }
        assertContains(e.message!!, "review-input.yaml: Liste `maschinell` fehlt (agent-input erneut ausführen)")
        assertFalse(root.resolve("review").exists())
        assertFalse(rd.resolve("review-stand.yaml").exists())
    }

    @Test
    fun `review-list überschreibt keine vorhandene Liste`() {
        prepare()
        ReviewList.list(root, "r1", git("$sha\n"))
        val before = root.resolve("review/7.yaml").readText()
        val e = assertThrows<IllegalArgumentException> { ReviewList.list(root, "r1", git("$sha\n")) }
        assertContains(e.message!!, "gibt es schon")
        assertEquals(before, root.resolve("review/7.yaml").readText())
    }

    @Test
    fun `review-list verlangt dieselbe PR-Nummer wie state-json`() {
        prepare(pr = 8)
        val e = assertThrows<IllegalArgumentException> { ReviewList.list(root, "r1", git("$sha\n")) }
        assertContains(e.message!!, "pr 8 weicht von state.json ab (7)")
        assertFalse(root.resolve("review").exists())
    }

    @Test
    fun `review-list schreibt nichts, wenn die Antwort ungültig ist`() {
        state()
        root.resolve(file).parent.createDirectories()
        write("review-input.yaml", "pr: 7\nart: spec\nchanged: [$file]\n")
        write("review-answer.yaml", "checkliste: []\nbefunde: []\n")
        assertThrows<IllegalArgumentException> { ReviewList.list(root, "r1", git("$sha\n")) }
        assertFalse(root.resolve("review").exists())
    }

    @Test
    fun `review-list ohne pr in der Eingabe meldet statt abzustürzen`() {
        prepare()
        write("review-input.yaml", "art: spec\nchanged: [$file]\n")
        assertContains(
            assertThrows<IllegalArgumentException> {
                ReviewList.list(root, "r1", git("$sha\n"))
            }.message!!,
            "pr fehlt oder ist keine Zahl",
        )
        assertFalse(root.resolve("review").exists())
    }
}
