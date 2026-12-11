package de.tiregelwerk.sync.review.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import de.tiregelwerk.sync.gemeinsam.umsetzung.ProcResult
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals

/** Maschinenteil der Zeilen 10 bis 12: Stand der Basis kommt aus `git show`, hier aus einer Tabelle. */
class ReviewMachineTest {
    @TempDir
    lateinit var root: Path

    private val comp = "data/model/components/a.yaml"
    private val facts = "data/facts/gemSpec_KT.yaml"

    private fun component(
        validFrom: String = "2020-01-01",
        type: String = "spec",
        revision: Int = 1,
        summary: String = "Liest Karten.",
        id: String = "a",
        validUntil: String? = null,
        basedOn: String = "[F-KT-001]",
        previous: String = "",
    ) = "id: $id\nname: A\nsummary: $summary\nbasedOn: $basedOn\nstatus: bestätigt\nvalidFrom: $validFrom\n" +
        (validUntil?.let { "validUntil: $it\n" } ?: "") +
        "revision: $revision\nlastChange: {type: $type, date: 2026-12-03, note: n}\n$previous"

    private val oldState =
        "previous:\n  - validFrom: 2020-01-01\n    validUntil: 2026-12-31\n    summary: Liest Karten.\n    basedOn: [F-KT-001]\n    status: bestätigt\n"

    private fun fact(
        id: String = "F-KT-001",
        type: String = "korrektur",
        revision: Int = 2,
        note: String = "n",
        statement: String = "Aussage.",
    ) = "- id: $id\n  source: gemSpec_KT\n  section: \"1\"\n  statement: $statement\n  revision: $revision\n" +
        "  lastChange: {type: $type, date: 2026-12-03, note: $note}\n"

    /** Schreibt [after] in den Worktree und [others] ohne sie zu ändern; [base] ist der Stand der Basis, was dort fehlt, ist neu. */
    private fun run(
        art: String,
        after: Map<String, String>,
        base: Map<String, String> = emptyMap(),
        others: Map<String, String> = emptyMap(),
        proposal: String? = null,
    ): Map<String, JsonNode> {
        (after + others).forEach { (path, text) -> root.resolve(path).also { it.parent.createDirectories() }.writeText(text) }
        root.resolve("data/model").createDirectories()
        val proposalFile = root.resolve("proposal.md").also { if (proposal != null) it.writeText(proposal) }
        val runner =
            Runner { _, cmd ->
                when {
                    "merge-base" in cmd -> ProcResult(0, "mb\n", "")
                    "--diff-filter=A" in cmd -> ProcResult(0, (after.keys - base.keys).joinToString("\n"), "")
                    else -> ProcResult(0, base.getValue(cmd.last().substringAfter(':')), "")
                }
            }
        val answers = ReviewMachine(root, proposalFile, art, Git(runner, "agent-input"), "origin/main").answers(after.keys.toList())
        return answers.associate { it["eintrag"] as String to RunFiles.yaml.valueToTree<JsonNode>(it) }
    }

    private fun JsonNode.rows() = this["antworten"].fields().asSequence().associate { it.key to it.value.asText() }

    private fun JsonNode.texts() = this["befunde"].map { it["zeile"].asText() + " " + it["ort"].asText() + " " + it["befund"].asText() }

    @Test
    fun `spec mit richtigem alten Stand ist in Zeile 11 ok, Zeile 10 bleibt beim pruefer`() {
        val a =
            run(
                "spec",
                mapOf(comp to component("2027-01-01", summary = "Liest und prüft Karten.", revision = 2, previous = oldState)),
                mapOf(
                    comp to component(validUntil = null),
                ),
            )
        assertEquals(mapOf("11" to "ok", "12" to "nicht betroffen"), a.getValue(comp).rows())
        assertEquals(emptyList(), a.getValue(comp).texts())
    }

    @Test
    fun `die Art des Eintrags muss zum Modus passen`() {
        val a =
            run(
                "spec",
                mapOf(
                    comp to
                        component(
                            "2027-01-01",
                            type = "korrektur",
                            revision = 2,
                            summary = "Neu.",
                            previous = oldState,
                        ),
                ),
                mapOf(
                    comp to component(),
                ),
            )
        assertEquals("befund", a.getValue(comp).rows()["10"])
        assertContains(a.getValue(comp).texts().first(), "10 $comp:a Eintrag a hat lastChange.type korrektur, der Lauf hat den Modus spec")
        val missing = run("spec", mapOf(facts to "- id: F-KT-001\n  revision: 1\n"))
        assertContains(missing.getValue(facts).texts().single(), "(fehlt)")
    }

    @Test
    fun `unveränderte Einträge zählen nicht für Zeile 10`() {
        val same = component(type = "neu")
        val a = run("spec", mapOf(comp to same), mapOf(comp to same))
        assertEquals(mapOf("11" to "nicht betroffen", "12" to "nicht betroffen"), a.getValue(comp).rows())
    }

    @Test
    fun `Zeile 11 meldet geänderte ID, altes validFrom und ein falsches previous`() {
        val old = component(validUntil = null)

        fun spec(after: String) = run("spec", mapOf(comp to after), mapOf(comp to old)).getValue(comp)
        assertEquals(
            listOf("11 $comp:id Die ID a wurde in b geändert"),
            spec(component("2027-01-01", id = "b", revision = 2, previous = oldState)).texts(),
        )
        assertEquals(
            listOf("11 $comp:validFrom validFrom 2020-01-01 ist nicht neuer als der alte Stand 2020-01-01"),
            spec(
                component("2020-01-01", revision = 2, summary = "Neu.", previous = oldState),
            ).texts().take(1),
        )
        val noState = spec(component("2027-01-01", revision = 2, summary = "Neu."))
        assertEquals(
            listOf("11 $comp:previous previous hat nicht genau einen neuen Stand vorn und die älteren unverändert dahinter"),
            noState.texts(),
        )
    }

    @Test
    fun `Zeile 11 vergleicht den ersten previous-Stand mit dem alten Stand`() {
        val old = component()

        fun texts(previous: String) =
            run("spec", mapOf(comp to component("2027-01-01", revision = 2, summary = "Neu.", previous = previous)), mapOf(comp to old))
                .getValue(comp)
                .texts()
        assertEquals(emptyList(), texts(oldState))
        assertContains(
            texts(oldState.replace("validFrom: 2020-01-01", "validFrom: 2019-01-01")).single(),
            "validFrom weicht vom alten Stand ab",
        )
        assertContains(texts(oldState.replace("Liest Karten.", "Etwas anderes.")).single(), "summary weicht vom alten Stand ab")
        assertContains(texts(oldState.replace("    summary: Liest Karten.\n", "")).single(), "summary fehlt")
        assertContains(texts(oldState.replace("    status", "    name: A\n    status")).single(), "name ist nicht geändert")
    }

    @Test
    fun `Zeile 11 verlangt, dass ältere previous-Stände unverändert dahinter stehen`() {
        val older =
            "previous:\n  - validFrom: 2010-01-01\n    validUntil: 2019-12-31\n    summary: Alt.\n    basedOn: [F-KT-001]\n    status: bestätigt\n"
        val old = component(validFrom = "2020-01-01", previous = older)
        val newState = oldState.removeSuffix("\n") + "\n" + older.removePrefix("previous:\n")

        fun texts(previous: String) =
            run("spec", mapOf(comp to component("2027-01-01", revision = 2, summary = "Neu.", previous = previous)), mapOf(comp to old))
                .getValue(comp)
                .texts()
        assertEquals(emptyList(), texts(newState))
        assertContains(texts(newState.replace("Alt.", "Anders.")).single(), "previous hat nicht genau einen neuen Stand vorn")
    }

    @Test
    fun `Zeile 11 betrifft nur geänderte Einträge, die es schon gab, und nur Modell-Dateien`() {
        assertEquals("nicht betroffen", run("spec", mapOf(comp to component("2027-01-01", revision = 2))).getValue(comp).rows()["11"])
        val f = run("spec", mapOf(facts to fact(type = "spec")), mapOf(facts to fact(type = "neu", revision = 1)))
        assertEquals("nicht betroffen", f.getValue(facts).rows()["11"])
    }

    @Test
    fun `im Modus neu und korrektur ist die jeweils andere Zeile nicht betroffen`() {
        val n = run("neu", mapOf(comp to component(type = "neu")))
        assertEquals(mapOf("11" to "nicht betroffen", "12" to "nicht betroffen"), n.getValue(comp).rows())
        val k = run("korrektur", mapOf(comp to component(type = "korrektur", revision = 2, summary = "Neu.")), mapOf(comp to component()))
        assertEquals(mapOf("11" to "nicht betroffen", "12" to "ok"), k.getValue(comp).rows())
    }

    private val dependent = mapOf(comp to component(type = "neu"))

    @Test
    fun `berichtigter Fakt nennt alle Einträge mit dem Fakt in basedOn stehen im Entwurf`() {
        val after = mapOf(facts to fact())
        val base = mapOf(facts to fact(type = "neu", revision = 1, statement = "Alt."))
        assertEquals("ok", run("korrektur", after, base, dependent, proposal = "Geprüft, unverändert: a\n").getValue(facts).rows()["12"])
        val notNamed = run("korrektur", after, base, dependent, proposal = "Geprüft, unverändert: ab, a-b, xa\n").getValue(facts)
        assertEquals(
            listOf("12 $facts:F-KT-001 Fakt F-KT-001 wurde berichtigt, diese Einträge mit dem Fakt in basedOn fehlen in proposal.md: a"),
            notNamed.texts(),
        )
        assertEquals("befund", run("korrektur", after, base, dependent).getValue(facts).rows()["12"])
        assertEquals("ok", run("korrektur", after, base, mapOf(comp to component(basedOn = "[F-KT-009]"))).getValue(facts).rows()["12"])
    }

    @Test
    fun `Lücke braucht einen neuen Fakt mit revision 1, Lücke in der note und Eintrag mit der ID in basedOn`() {
        val taker = mapOf(comp to component(type = "korrektur", revision = 2, basedOn = "[F-KT-002]"))
        val base = mapOf(facts to fact(id = "F-KT-001", type = "neu", revision = 1))

        fun gap(
            f: String,
            others: Map<String, String> = taker,
        ) = run("korrektur", mapOf(facts to fact(id = "F-KT-001", type = "neu", revision = 1) + f), base, others).getValue(facts)
        assertEquals("ok", gap(fact("F-KT-002", revision = 1, note = "Lücke")).rows()["12"])
        val bad = gap(fact("F-KT-002", revision = 2, note = "x"), dependent)
        assertEquals(
            listOf(
                "12 $facts:F-KT-002 Der neue Fakt F-KT-002 aus einer Lücke hat nicht revision 1",
                "12 $facts:F-KT-002 Die note von F-KT-002 nennt keine Lücke",
                "12 $facts:F-KT-002 Kein Eintrag nimmt F-KT-002 in basedOn auf",
            ),
            bad.texts(),
        )
    }

    @Test
    fun `korrektur legt keinen neuen Eintrag, keine neue Quelle und ändert keine Gültigkeit`() {
        val src = "data/sources/gemSpec_KT.yaml"
        val added = run("korrektur", mapOf(comp to component(type = "korrektur"), src to "id: gemSpec_KT\nlastChange: {type: korrektur}\n"))
        assertEquals(listOf("12 $comp Eine korrektur legt keinen neuen Eintrag und keine neue Quelle an"), added.getValue(comp).texts())
        assertContains(added.getValue(src).texts().single(), "keine neue Quelle")
        val old = component(validUntil = "2030-01-01")

        fun validity(after: String) = run("korrektur", mapOf(comp to after), mapOf(comp to old)).getValue(comp)
        assertEquals("ok", validity(component(type = "korrektur", revision = 2, validUntil = "2030-01-01", summary = "Neu.")).rows()["12"])
        assertEquals(
            listOf(
                "12 $comp:validFrom Eine korrektur ändert validFrom von a",
                "12 $comp:validUntil Eine korrektur ändert validUntil von a",
            ),
            validity(component("2021-01-01", type = "korrektur", revision = 2, validUntil = null)).texts(),
        )
    }
}
