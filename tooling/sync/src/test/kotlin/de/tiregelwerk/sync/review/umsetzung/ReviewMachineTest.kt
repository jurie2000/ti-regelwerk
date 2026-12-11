package de.tiregelwerk.sync.review.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import de.tiregelwerk.sync.gemeinsam.umsetzung.ProcResult
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals

/** Vorabprüfung der Zeilen 10 bis 12 gegen ein echtes git-Repo: Basis auf `main`, der PR auf dem Branch `pr`. */
class ReviewMachineTest {
    @TempDir
    lateinit var tmp: Path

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

    private fun newFact(
        id: String = "F-KT-001",
        statement: String = "Alt.",
    ) = fact(id, type = "neu", revision = 1, statement = statement)

    private fun git(
        repo: Path,
        vararg args: String,
    ) = SystemRunner.run(repo, listOf("git") + args).also { check(it.exit == 0) { "git ${args.toList()}: ${it.err}" } }

    private fun put(
        repo: Path,
        path: String,
        text: String,
    ) = repo.resolve(path).also { it.parent.createDirectories() }.writeText(text)

    private fun commit(
        repo: Path,
        message: String,
    ) {
        git(repo, "add", "-A")
        git(repo, "-c", "user.name=t", "-c", "user.email=t@example.org", "commit", "-q", "--allow-empty", "-m", message)
    }

    /** Neues Repo: [base] und [others] auf `main`, dann auf `pr` [after] schreiben und [deleted] löschen. */
    private fun repo(
        base: Map<String, String>,
        after: Map<String, String>,
        others: Map<String, String> = emptyMap(),
        deleted: List<String> = emptyList(),
    ): Path {
        val repo = Files.createTempDirectory(tmp, "repo")
        git(repo, "init", "-q", "-b", "main")
        (base + others).forEach { (path, text) -> put(repo, path, text) }
        commit(repo, "base")
        git(repo, "switch", "-q", "-c", "pr")
        after.forEach { (path, text) -> put(repo, path, text) }
        deleted.forEach { repo.resolve(it).deleteExisting() }
        commit(repo, "pr")
        return repo
    }

    /** [base] ist der Stand der Basis, [after] der des PR; was in [others] steht, gibt es auf beiden Seiten unverändert. */
    private fun run(
        art: String,
        after: Map<String, String>,
        base: Map<String, String> = emptyMap(),
        others: Map<String, String> = emptyMap(),
        proposal: String? = null,
        changed: List<String> = after.keys.sorted(),
        deleted: List<String> = emptyList(),
        runner: Runner = SystemRunner,
        worktree: Map<String, String> = emptyMap(),
    ): Map<String, JsonNode> {
        val repo = repo(base, after, others, deleted)
        worktree.forEach { (path, text) -> put(repo, path, text) }
        val proposalFile = repo.resolve("proposal.md").also { if (proposal != null) it.writeText(proposal) }
        val answers = ReviewMachine(repo, proposalFile, art, Git(runner, "agent-input"), "main").answers(changed)
        return answers.associate { it["eintrag"] as String to RunFiles.yaml.valueToTree<JsonNode>(it) }
    }

    private fun JsonNode.rows() = this["antworten"].fieldNames().asSequence().associateWith { this["antworten"][it].asText() }

    private fun JsonNode.texts() = this["befunde"].map { it["zeile"].asText() + " " + it["ort"].asText() + " " + it["befund"].asText() }

    /** Alter Stand ohne `summary`: für Änderungen, die `summary` nicht anfassen. */
    private val stateWithoutSummary = oldState.replace("    summary: Liest Karten.\n", "")

    private val none = mapOf("11" to "nicht betroffen", "12" to "nicht betroffen")

    private fun specChange(
        after: String,
        old: String = component(),
    ) = run("spec", mapOf(comp to after), mapOf(comp to old)).getValue(comp)

    @Test
    fun `spec mit richtigem alten Stand ist in Zeile 11 ok, Zeile 10 bleibt beim pruefer`() {
        val a = specChange(component("2027-01-01", summary = "Liest und prüft Karten.", revision = 2, previous = oldState))
        assertEquals(mapOf("11" to "ok", "12" to "nicht betroffen"), a.rows())
        assertEquals(emptyList(), a.texts())
    }

    @Test
    fun `die Art des Eintrags muss zum Modus passen`() {
        val a = specChange(component("2027-01-01", type = "korrektur", revision = 2, summary = "Neu.", previous = oldState))
        assertEquals("befund", a.rows()["10"])
        assertEquals(listOf("10 $comp:a Eintrag a hat lastChange.type korrektur, der Lauf hat den Modus spec"), a.texts())
        val missing = run("spec", mapOf(facts to "- id: F-KT-001\n  revision: 1\n")).getValue(facts)
        assertEquals(
            listOf("10 $facts:F-KT-001 Eintrag F-KT-001 hat lastChange.type (fehlt), der Lauf hat den Modus spec"),
            missing.texts(),
        )
    }

    @Test
    fun `unveränderte Einträge zählen nicht für Zeile 10, auch nicht in einer Datei mit mehreren Einträgen`() {
        val same = component(type = "neu")
        assertEquals(none, run("spec", mapOf(comp to same), mapOf(comp to same)).getValue(comp).rows())
        val two = newFact("F-KT-001") + newFact("F-KT-002")
        val wrong = newFact("F-KT-001") + fact("F-KT-002", type = "korrektur", revision = 2, statement = "Neu.")
        val a = run("spec", mapOf(facts to wrong), mapOf(facts to two)).getValue(facts)
        assertEquals(
            listOf("10 $facts:F-KT-002 Eintrag F-KT-002 hat lastChange.type korrektur, der Lauf hat den Modus spec"),
            a.texts(),
        )
        assertEquals(mapOf("10" to "befund") + none, a.rows())
    }

    @Test
    fun `Zeile 10 gilt in jedem Modus`() {
        val n = run("neu", mapOf(comp to component(type = "spec"))).getValue(comp)
        assertEquals(listOf("10 $comp:a Eintrag a hat lastChange.type spec, der Lauf hat den Modus neu"), n.texts())
        val k = run("korrektur", mapOf(comp to component(type = "spec", revision = 2, summary = "Neu.")), mapOf(comp to component()))
        assertEquals(listOf("10 $comp:a Eintrag a hat lastChange.type spec, der Lauf hat den Modus korrektur"), k.getValue(comp).texts())
    }

    @Test
    fun `Zeile 11 meldet geänderte ID, altes validFrom, fehlendes validFrom und ein falsches previous`() {
        assertEquals(
            listOf("11 $comp:a Eintrag a fehlt im neuen Stand, er wurde gelöscht", "11 $comp:id Die ID a wurde in b geändert"),
            specChange(component("2027-01-01", id = "b", revision = 2, previous = oldState)).texts(),
        )
        assertEquals(
            listOf("11 $comp:validFrom validFrom 2020-01-01 ist nicht neuer als der alte Stand 2020-01-01"),
            specChange(component("2020-01-01", revision = 2, summary = "Neu.", previous = oldState)).texts(),
        )
        val noDate = component("2027-01-01", revision = 2, summary = "Neu.", previous = oldState).replace("validFrom: 2027-01-01\n", "")
        assertEquals(
            listOf("11 $comp:validFrom validFrom (fehlt) ist nicht neuer als der alte Stand 2020-01-01"),
            specChange(noDate).texts(),
        )
        assertEquals(
            listOf("11 $comp:previous previous hat nicht genau einen neuen Stand vorn und die älteren unverändert dahinter"),
            specChange(component("2027-01-01", revision = 2, summary = "Neu.")).texts(),
        )
    }

    @Test
    fun `Zeile 11 vergleicht den ersten previous-Stand mit dem alten Stand`() {
        fun texts(previous: String) = specChange(component("2027-01-01", revision = 2, summary = "Neu.", previous = previous)).texts()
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
    fun `Zeile 11 mit geändertem basedOn und status verlangt die Werte des alten Standes`() {
        val oldState = stateWithoutSummary

        fun after(previous: String) =
            component("2027-01-01", revision = 2, basedOn = "[F-KT-002]", previous = previous)
                .replace("\nstatus: bestätigt\n", "\nstatus: plausibel\n")
        assertEquals(mapOf("11" to "ok", "12" to "nicht betroffen"), specChange(after(oldState)).rows())
        assertEquals(emptyList(), specChange(after(oldState)).texts())
        assertEquals(
            listOf("11 $comp:previous Erster Stand in previous: basedOn weicht vom alten Stand ab"),
            specChange(after(oldState.replace("basedOn: [F-KT-001]", "basedOn: [F-KT-002]"))).texts(),
        )
        assertEquals(
            listOf("11 $comp:previous Erster Stand in previous: status fehlt"),
            specChange(after(oldState.replace("    status: bestätigt\n", ""))).texts(),
        )
    }

    @Test
    fun `Zeile 11 lässt ein Feld frei, das nur im neuen Stand steht`() {
        val added = component("2027-01-01", revision = 2, previous = stateWithoutSummary) + "description: Neu dazu.\n"
        assertEquals(emptyList(), specChange(added).texts())
        val listed = stateWithoutSummary + "    description: Neu dazu.\n"
        assertEquals(emptyList(), specChange(component("2027-01-01", revision = 2, previous = listed) + "description: Neu dazu.\n").texts())
    }

    @Test
    fun `Zeile 11 verlangt, dass ältere previous-Stände unverändert dahinter stehen`() {
        val older =
            "previous:\n  - validFrom: 2010-01-01\n    validUntil: 2019-12-31\n    summary: Alt.\n    basedOn: [F-KT-001]\n    status: bestätigt\n"
        val old = component(validFrom = "2020-01-01", previous = older)
        val newState = oldState.removeSuffix("\n") + "\n" + older.removePrefix("previous:\n")

        fun texts(previous: String) = specChange(component("2027-01-01", revision = 2, summary = "Neu.", previous = previous), old).texts()
        assertEquals(emptyList(), texts(newState))
        assertContains(texts(newState.replace("Alt.", "Anders.")).single(), "previous hat nicht genau einen neuen Stand vorn")
    }

    @Test
    fun `Zeile 11 betrifft nur geänderte Einträge, die es schon gab, und nur Modell-Dateien`() {
        assertEquals("nicht betroffen", run("spec", mapOf(comp to component("2027-01-01", revision = 2))).getValue(comp).rows()["11"])
        val f = run("spec", mapOf(facts to fact(type = "spec")), mapOf(facts to newFact()))
        assertEquals("nicht betroffen", f.getValue(facts).rows()["11"])
    }

    @Test
    fun `Zeile 11 hat keine Aussage ohne genau einen Eintrag mit ID auf beiden Seiten`() {
        val two = "- id: a\n  revision: 1\n- id: b\n  revision: 1\n"
        val one =
            run(
                "spec",
                mapOf(comp to "- id: a\n  revision: 2\n  lastChange: {type: spec}\n- id: b\n  revision: 1\n"),
                mapOf(
                    comp to two,
                ),
            )
        assertEquals(mapOf("12" to "nicht betroffen"), one.getValue(comp).rows())
        val noId = run("spec", mapOf(comp to "name: B\nrevision: 2\nlastChange: {type: spec}\n"), mapOf(comp to "name: A\nrevision: 1\n"))
        assertEquals(mapOf("12" to "nicht betroffen"), noId.getValue(comp).rows())
        assertEquals(emptyList(), noId.getValue(comp).texts())
    }

    @Test
    fun `im Modus neu und korrektur ist die jeweils andere Zeile nicht betroffen`() {
        assertEquals(none, run("neu", mapOf(comp to component(type = "neu"))).getValue(comp).rows())
        val k = run("korrektur", mapOf(comp to component(type = "korrektur", revision = 2, summary = "Neu.")), mapOf(comp to component()))
        assertEquals(mapOf("11" to "nicht betroffen", "12" to "ok"), k.getValue(comp).rows())
    }

    private val dependent = mapOf(comp to component(type = "neu"))

    private fun correct(
        others: Map<String, String> = dependent,
        proposal: String? = null,
        after: Map<String, String> = mapOf(facts to fact()),
        base: Map<String, String> = mapOf(facts to newFact()),
        changed: List<String> = listOf(facts),
    ) = run("korrektur", after, base, others, proposal, changed).getValue(facts)

    @Test
    fun `berichtigter Fakt nennt alle Einträge mit dem Fakt in basedOn im Entwurf`() {
        assertEquals("ok", correct(proposal = "Geprüft, unverändert: a\n").rows()["12"])
        val notNamed = correct(proposal = "Geprüft, unverändert: ab, a-b, xa\n")
        assertEquals(
            listOf("12 $facts:F-KT-001 Fakt F-KT-001 wurde berichtigt, diese Einträge mit dem Fakt in basedOn fehlen in proposal.md: a"),
            notNamed.texts(),
        )
        assertEquals("befund", correct().rows()["12"])
        assertEquals("ok", correct(mapOf(comp to component(basedOn = "[F-KT-009]"))).rows()["12"])
    }

    @Test
    fun `die Nennung in proposal-md ist eine Suche nach dem ganzen Wort, auch ohne Aufzählung`() {
        assertEquals("ok", correct(proposal = "Der Eintrag a wurde geprüft und bleibt, wie er ist.\n").rows()["12"])
        assertEquals("ok", correct(proposal = "- a\n").rows()["12"])
        assertEquals("befund", correct(proposal = "Das Wort aber enthält den Eintrag nicht als ganzes Wort.\n").rows()["12"])
    }

    @Test
    fun `abhängig ist auch ein Eintrag, der den Fakt nur in previous oder in steps nennt`() {
        val inPrevious = "previous:\n  - validFrom: 2019-01-01\n    basedOn: [F-KT-001]\n"
        val onlyPrevious = mapOf(comp to component(basedOn = "[F-KT-009]", previous = inPrevious))
        assertContains(correct(onlyPrevious).texts().single(), "proposal.md: a")
        val flow = "id: f\nname: F\nsteps:\n  - {from: a, to: b, basedOn: [F-KT-001]}\n"
        val onlySteps = mapOf("data/model/flows/f.yaml" to flow)
        assertContains(correct(onlySteps).texts().single(), "proposal.md: f")
    }

    @Test
    fun `abhängige Einträge zählen aus der Basis und aus dem PR zusammen`() {
        // Im PR nimmt a den Fakt nicht mehr auf, b erst im PR: beide sind abhängig.
        val a = component(basedOn = "[F-KT-009]", type = "korrektur", revision = 2)
        val b = component(id = "b", type = "neu")
        val result =
            run(
                "korrektur",
                mapOf(facts to fact(), comp to a, "data/model/components/b.yaml" to b),
                mapOf(facts to newFact(), comp to component()),
                changed = listOf(facts),
            ).getValue(facts)
        assertContains(result.texts().single(), "proposal.md: a, b")
    }

    @Test
    fun `berichtigt ist ein Fakt mit geänderter Aussage, auch ohne den Typ korrektur`() {
        val spec = fact(type = "spec", statement = "Neu formuliert.")
        val a = correct(after = mapOf(facts to spec), proposal = "")
        assertEquals(
            listOf(
                "10 $facts:F-KT-001 Eintrag F-KT-001 hat lastChange.type spec, der Lauf hat den Modus korrektur",
                "12 $facts:F-KT-001 Fakt F-KT-001 wurde berichtigt, diese Einträge mit dem Fakt in basedOn fehlen in proposal.md: a",
            ),
            a.texts(),
        )
        val sameStatement = correct(after = mapOf(facts to fact(type = "spec", statement = "Alt.")), proposal = "")
        assertEquals(
            listOf("10 $facts:F-KT-001 Eintrag F-KT-001 hat lastChange.type spec, der Lauf hat den Modus korrektur"),
            sameStatement.texts(),
        )
    }

    @Test
    fun `ohne data-model gibt es keine abhängigen Einträge`() {
        assertEquals("ok", correct(others = emptyMap()).rows()["12"])
    }

    @Test
    fun `Lücke braucht einen neuen Fakt mit revision 1, Lücke in der note und Eintrag mit der ID in basedOn`() {
        val taker = component(type = "korrektur", revision = 2, basedOn = "[F-KT-002]")

        fun gap(
            f: String,
            others: Map<String, String> = emptyMap(),
        ) = run(
            "korrektur",
            mapOf(facts to newFact() + f, comp to taker),
            mapOf(facts to newFact(), comp to component()),
            others,
            changed = listOf(facts),
        ).getValue(facts)
        assertEquals("ok", gap(fact("F-KT-002", revision = 1, note = "Lücke")).rows()["12"])
        val bad = gap(fact("F-KT-002", revision = 2, note = "x"))
        assertEquals(emptyList(), bad.texts().filter { "Kein Eintrag" in it })
        val untaken =
            run(
                "korrektur",
                mapOf(facts to newFact() + fact("F-KT-002", revision = 2, note = "x")),
                mapOf(facts to newFact()),
                dependent,
            ).getValue(facts)
        assertEquals(
            listOf(
                "12 $facts:F-KT-002 Der neue Fakt F-KT-002 aus einer Lücke hat nicht revision 1",
                "12 $facts:F-KT-002 Die note von F-KT-002 nennt keine Lücke",
                "12 $facts:F-KT-002 Kein Eintrag nimmt F-KT-002 in basedOn auf",
            ),
            untaken.texts(),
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

    @Test
    fun `eine Änderung erhöht revision genau um 1, bei spec und bei korrektur`() {
        val spec = specChange(component("2027-01-01", summary = "Neu.", previous = oldState))
        assertEquals(listOf("11 $comp:a Eintrag a geändert, aber revision ist nicht 1 plus 1"), spec.texts())
        assertEquals("revision auf 2 setzen", spec["befunde"][0]["fix"].asText())

        fun korrektur(revision: Int) =
            run(
                "korrektur",
                mapOf(comp to component(type = "korrektur", revision = revision, summary = "Neu.")),
                mapOf(comp to component()),
            ).getValue(comp)
        assertEquals(emptyList(), korrektur(2).texts())
        assertEquals(listOf("12 $comp:a Eintrag a geändert, aber revision ist nicht 1 plus 1"), korrektur(3).texts())
    }

    @Test
    fun `eine korrektur mit neuem Stand in previous ist eine spec-Änderung`() {
        val a =
            run("korrektur", mapOf(comp to component(type = "korrektur", revision = 2, previous = oldState)), mapOf(comp to component()))
        assertEquals(
            listOf("12 $comp:a Eine korrektur ändert previous von a, ein neuer Stand dort gehört zu spec"),
            a.getValue(comp).texts(),
        )
    }

    @Test
    fun `ein gelöschter Eintrag in einer Datei mit mehreren Einträgen wird gemeldet`() {
        val a = run("korrektur", mapOf(facts to fact("F-KT-001")), mapOf(facts to fact("F-KT-001", revision = 1) + newFact("F-KT-002")))
        assertEquals(
            listOf("12 $facts:F-KT-002 Eintrag F-KT-002 fehlt im neuen Stand, er wurde gelöscht"),
            a.getValue(facts).texts().filter { "fehlt im neuen" in it },
        )
    }

    @Test
    fun `gelöschte Dateien unter data sind Befunde, außer der Archiv-Befehl hat sie verschoben`() {
        val gone = "data/facts/gemSpec_Alt.yaml"
        val keep = mapOf(comp to component(type = "korrektur", revision = 2, summary = "Neu."))
        val base = mapOf(comp to component(), gone to newFact("F-AL-001"))

        fun removal(extra: Map<String, String> = emptyMap()) =
            run("korrektur", keep + extra, base, changed = listOf(comp), deleted = listOf(gone)).getValue(comp)
        assertEquals(
            listOf("12 $comp Datei $gone wurde gelöscht und nicht nach archive/ verschoben"),
            removal().texts(),
        )
        assertEquals("befund", removal().rows()["12"])
        assertEquals(emptyList(), removal(mapOf("archive/2026/facts/gemSpec_Alt.yaml" to newFact("F-AL-001"))).texts())
        assertEquals(1, removal(mapOf("archive/2026/facts/gemSpec_Neu.yaml" to newFact("F-AL-001"))).texts().size)
        val spec =
            run(
                "spec",
                mapOf(comp to component("2027-01-01", revision = 2, summary = "Neu.", previous = oldState)),
                base,
                changed = listOf(comp),
                deleted = listOf(gone),
            )
        assertEquals("11 $comp Datei $gone wurde gelöscht und nicht nach archive/ verschoben", spec.getValue(comp).texts().single())
        val neu = run("neu", mapOf(comp to component(type = "neu")), base, changed = listOf(comp), deleted = listOf(gone))
        assertEquals("10 $comp Datei $gone wurde gelöscht und nicht nach archive/ verschoben", neu.getValue(comp).texts().single())
    }

    @Test
    fun `nur yaml-Dateien unter model, facts und sources werden gelesen`() {
        val a =
            run(
                "spec",
                mapOf(
                    "data/meta.yaml" to "{kaputt",
                    "data/LICENSE" to "Text: [",
                    "data/facts/notes.txt" to "{kaputt",
                    "data/x.yaml" to "{kaputt",
                ),
            )
        assertEquals(setOf("data/meta.yaml", "data/LICENSE", "data/facts/notes.txt", "data/x.yaml"), a.keys)
        a.values.forEach {
            assertEquals(emptyMap(), it.rows())
            assertEquals(emptyList(), it.texts())
        }
    }

    @Test
    fun `der Kopfstand kommt aus git, nicht aus dem Arbeitsbaum`() {
        val committed = component(type = "spec")
        val a = run("spec", mapOf(comp to committed), worktree = mapOf(comp to component(type = "korrektur")))
        assertEquals(emptyList(), a.getValue(comp).texts())
    }

    @Test
    fun `Fehler beim Lesen nennen Datei und Basis`() {
        val after = mapOf(comp to component("2027-01-01", revision = 2, previous = oldState))
        val failing = Runner { dir, cmd -> if ("show" in cmd) ProcResult(128, "", "fatal: kaputt") else SystemRunner.run(dir, cmd) }
        val base = assertThrows<IllegalArgumentException> { run("spec", after, mapOf(comp to component()), runner = failing) }
        assertContains(base.message!!, "agent-input: $comp auf der Basis main nicht lesbar")
        assertContains(base.message!!, "fatal: kaputt")
        val head = Runner { dir, cmd -> if ("HEAD:$comp" in cmd) ProcResult(128, "", "fatal: kaputt") else SystemRunner.run(dir, cmd) }
        assertContains(
            assertThrows<IllegalArgumentException> { run("spec", after, mapOf(comp to component()), runner = head) }.message!!,
            "agent-input: $comp auf HEAD nicht lesbar",
        )
    }

    @Test
    fun `kaputtes YAML der Basis oder des Kopfstands nennt die Datei`() {
        val oldBroken = assertThrows<IllegalArgumentException> { run("spec", mapOf(comp to component()), mapOf(comp to "{kaputt")) }
        assertContains(oldBroken.message!!, "agent-input: $comp auf der Basis main ist kein gültiges YAML")
        val newBroken = assertThrows<IllegalArgumentException> { run("spec", mapOf(comp to "{kaputt"), mapOf(comp to component())) }
        assertContains(newBroken.message!!, "agent-input: $comp auf HEAD ist kein gültiges YAML")
        val model =
            assertThrows<IllegalArgumentException> {
                run(
                    "korrektur",
                    mapOf(facts to fact()),
                    mapOf(facts to newFact()),
                    mapOf("data/model/components/x.yaml" to "{kaputt"),
                    changed = listOf(facts),
                )
            }
        assertContains(model.message!!, "agent-input: data/model/components/x.yaml auf der Basis main ist kein gültiges YAML")
    }

    @Test
    fun `mit echtem git und ReviewInput - geändert, neu, umbenannt, gelöscht und ein Pfad mit Umlaut und Leerzeichen`() {
        val old = "data/model/components/old.yaml"
        val gone = "data/model/components/gone.yaml"
        val umlaut = "data/model/components/ä b.yaml"
        val repo =
            repo(
                base = mapOf(comp to component(), old to component(id = "old"), gone to component(id = "gone")),
                after =
                    mapOf(
                        comp to component("2027-01-01", revision = 2, summary = "Neu.", previous = oldState),
                        umlaut to component(id = "old"),
                    ),
                deleted = listOf(old, gone),
            )
        put(repo, "runs/r1/auftrag.yaml", "mode: spec\narea: Test\nkeywords: [a, b, c]\n")
        put(repo, "runs/r1/state.json", "{\"runId\":\"r1\",\"steps\":[],\"status\":\"running\",\"pr\":\"https://github.com/o/r/pull/7\"}")
        val file = ReviewInput.write(repo, "r1", SystemRunner, "main")
        val tree = RunFiles.yaml.readTree(file.toFile())
        assertEquals(listOf(comp, umlaut), tree["changed"].map { it.asText() })
        val (first, second) = tree["maschinell"].toList()
        assertEquals(mapOf("11" to "befund", "12" to "nicht betroffen"), first.rows())
        assertEquals(
            listOf(
                "11 $comp Datei $gone wurde gelöscht und nicht nach archive/ verschoben",
                "11 $comp Datei $old wurde gelöscht und nicht nach archive/ verschoben",
            ),
            first.texts(),
        )
        assertEquals(umlaut, second["eintrag"].asText())
        assertEquals(none, second.rows())
        assertEquals(emptyList(), second.texts())
    }
}
