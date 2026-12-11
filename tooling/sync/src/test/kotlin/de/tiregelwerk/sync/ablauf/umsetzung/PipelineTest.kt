package de.tiregelwerk.sync.ablauf.umsetzung

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunState
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import de.tiregelwerk.sync.run
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * P-008 und R-006: Trockenlauf mit Fixtures, ohne Netz, mit Quelle aus Datei: alle Zwischendateien, ein lokaler Branch und
 * danach der Review-Ablauf (review, fix, abnahme).
 */
class PipelineTest {
    @TempDir
    lateinit var tmp: Path

    private val today = LocalDate.parse("2026-12-07")
    private val schema = Path.of("../../schema").toAbsolutePath().normalize()
    private lateinit var repo: Path
    private lateinit var fx: Path

    private fun sh(vararg cmd: String) =
        SystemRunner
            .run(repo, cmd.toList())
            .also { check(it.exit == 0) { it.err } }
            .out
            .trim()

    private fun copy(
        from: Path,
        to: Path,
    ) = from.toFile().copyRecursively(to.toFile())

    @BeforeEach
    fun setup() {
        fx = tmp.resolve("fx").also { copy(Path.of("src/test/resources/dryrun"), it) }
        switchToNewRepo("repo")
    }

    /** Legt unter [name] ein frisches Git-Repo mit den Fixture-Daten an und macht es zum aktuellen [repo]. */
    private fun switchToNewRepo(name: String) {
        repo = tmp.resolve(name).also { Files.createDirectories(it) }
        copy(Path.of("../model/src/test/resources/fixtures/data"), repo.resolve("data"))
        sh("git", "init", "-q", "-b", "main")
        sh("git", "config", "user.email", "t@example.org")
        sh("git", "config", "user.name", "Test")
        sh("git", "add", ".")
        sh("git", "commit", "-q", "-m", "start")
    }

    private fun pipeline(id: String = "r1") = Pipeline(repo, id, fx, schema, today)

    private fun status(
        state: RunState,
        step: String,
    ) = state.steps.first { it.id == step }.status

    @Test
    fun `Trockenlauf erzeugt alle Zwischendateien und einen lokalen Branch, pusht aber nichts`() {
        val state = pipeline().run(auftrag = "Demo-Kartenterminal aufnehmen")
        assertEquals("waiting_for_human", state.status)
        assertEquals(RunState.STEPS.dropLast(1).map { "done" } + "waiting_for_human", state.steps.map { it.status })
        val run = repo.resolve("runs/r1")
        listOf(
            "auftrag.yaml",
            "catalog.yaml",
            "selection.yaml",
            "selection-review.yaml",
            "scope.yaml",
            "sources.yaml",
            "text/gemSpec_Demo/toc.yaml",
            "text/gemSpec_Demo/4.2.txt",
            "text/gemSpec_Demo/meta.yaml",
            "text/gemSpec_Demo/requirements.yaml",
            "candidates.yaml",
            "coverage.yaml",
            "coverage-result.yaml",
            "located.yaml",
            "verify-input.yaml",
            "verified.yaml",
            "fact-ids.yaml",
            "proposal.md",
            "pruefbericht.md",
            "pr-body.md",
            "review-input.yaml",
            "review-answer.yaml",
            "review-stand.yaml",
            "abnahme.yaml",
            "state.json",
        ).forEach { assertTrue(run.resolve(it).exists(), "$it fehlt") }
        assertTrue(repo.resolve("runs/latest.json").exists())
        assertTrue(repo.resolve("review/1.yaml").exists(), "Befundliste liegt wie im echten Lauf unter review/")
        assertFalse(run.resolve("review").exists())

        val ids = run.resolve("fact-ids.yaml").readText()
        assertTrue(ids.contains("candidate: K-001") && ids.contains("id: F-DEMO-001") && ids.contains("DEMO"), ids)
        assertTrue(repo.resolve("data/facts/gemSpec_Demo.yaml").readText().contains("id: F-DEMO-001"), "Fixture passt zum Werkzeug")
        assertTrue(run.resolve("sources.yaml").readText().contains("status: neu"))
        val meta = run.resolve("text/gemSpec_Demo/meta.yaml").readText()
        assertTrue(meta.contains("title: Spezifikation Demo-Kartenterminal") && meta.contains("releaseDate: 2026-06-15"), meta)
        assertTrue(run.resolve("text/gemSpec_Demo/4.2.txt").readText().contains("MUSS mit höchstens einem Demo-Konnektor"))
        val requirements = run.resolve("text/gemSpec_Demo/requirements.yaml").readText()
        assertTrue(requirements.contains("id: A_90001") && requirements.contains("title: Anhang-Anforderung"), requirements)
        assertTrue(run.resolve("text/gemSpec_Demo/toc.yaml").readText().contains("requirements: 2"))
        assertTrue(run.resolve("pr-body.md").readText().contains("### Abdeckung"))
        assertTrue(
            state.steps
                .first { it.id == "extract" }
                .note!!
                .contains("Abdeckung vollständig"),
        )
        val located = run.resolve("located.yaml").readText()
        assertTrue(located.contains("status: gefunden") && located.contains("requirement: A_90001") && located.contains("keyword: MUSS"))
        assertTrue(located.contains("confidence: hoch") && !located.contains("warnings"))
        assertTrue(located.contains("link: https://gemspec.gematik.de/docs/gemSpec/gemSpec_Demo/gemSpec_Demo_V1.0.0/#A_90001"))

        val branch = "sync/neu-2026-12-07-demo-kartenterminal"
        assertEquals(branch, sh("git", "rev-parse", "--abbrev-ref", "HEAD"))
        assertEquals(
            setOf("data/facts/gemSpec_Demo.yaml", "data/model/components/demo-kartenterminal.yaml", "data/sources/gemSpec_Demo.yaml"),
            sh("git", "show", "--name-only", "--format=", "HEAD").lines().toSet(),
        )
        assertEquals("", sh("git", "remote"), "kein Remote, nichts gepusht")
        assertTrue(
            state.steps
                .first { it.id == "pr" }
                .note!!
                .contains("lokal"),
        )
        assertTrue(run.resolve("pr-body.md").readText().startsWith("# Demo-Kartenterminal aufnehmen"))
        assertTrue(run.resolve("pr-body.md").readText().contains("## Prüfbericht"))
        assertTrue("`proposal.md` fehlt" !in run.resolve("pruefbericht.md").readText(), "feste Überschriften der Fixture vollständig")
    }

    @Test
    fun `Trockenlauf hinterlässt außerhalb von runs nur den Daten-Commit`() {
        Files.copy(Path.of("../../.gitignore"), repo.resolve(".gitignore"))
        sh("git", "add", ".gitignore")
        sh("git", "commit", "-q", "-m", "gitignore")

        pipeline().run()

        assertEquals("", sh("git", "status", "--porcelain", "--untracked-files=all"))
        val committed = sh("git", "diff", "--name-only", "main", "HEAD").lines()
        assertTrue(committed.isNotEmpty() && committed.all { it.startsWith("data/") }, "$committed")
        val ignored = sh("git", "ls-files", "--others", "--ignored", "--exclude-standard").lines()
        assertTrue(ignored.all { it.startsWith("runs/") || it.startsWith("review/") }, "$ignored")
    }

    @Test
    fun `mit stop-after verify laufen die späteren Schritte nicht und es gibt keinen Branch`() {
        val state = pipeline().run(stopAfter = "verify")
        assertEquals("done", state.status)
        assertEquals(
            RunState.STEPS.take(5).map { "done" } + RunState.STEPS.drop(5).map { "skipped" },
            state.steps.map { it.status },
        )
        assertTrue(repo.resolve("runs/r1/verified.yaml").exists())
        assertFalse(repo.resolve("runs/r1/proposal.md").exists())
        assertEquals("main", sh("git", "rev-parse", "--abbrev-ref", "HEAD"))
        assertEquals("main", sh("git", "branch", "--format=%(refname:short)"))
        assertFalse(repo.resolve("data/sources/gemSpec_Demo.yaml").exists())
    }

    @Test
    fun `discover nennt die Zahl der Lücken, entschiedene Lücke geht durch, Auswahl ohne Grund scheitert`() {
        val first = pipeline("a").run(stopAfter = "discover")
        assertTrue(
            first.steps
                .first { it.id == "discover" }
                .note!!
                .endsWith("1 gewählt, 0 Lücken"),
            first.steps.toString(),
        )
        val anderes = "https://gemspec.gematik.de/docs/gemSpec/gemSpec_Anderes/"
        fx.resolve("llm/selection-review.yaml").writeText("gaps:\n  - {url: \"$anderes\", reason: Gegenstelle fehlt.}\n")
        fx.resolve("llm/selection.yaml").writeText(
            Path
                .of(
                    "src/test/resources/dryrun/llm/selection.yaml",
                ).readText() + "excluded:\n  - {url: \"$anderes\", reason: Kein Bezug.}\n",
        )
        val second = pipeline("b").run(stopAfter = "discover")
        assertEquals("done", status(second, "discover"))
        assertTrue(
            second.steps
                .first { it.id == "discover" }
                .note!!
                .endsWith("1 Lücken"),
        )
        fx
            .resolve(
                "llm/selection.yaml",
            ).writeText("selected:\n  - {url: \"https://gemspec.gematik.de/docs/gemSpec/gemSpec_Demo/gemSpec_Demo_V1.0.0/\"}\n")
        assertEquals("failed", status(pipeline("c").run(stopAfter = "discover"), "discover"))
    }

    @Test
    fun `offene Lücke des lueckenpruefer lässt discover scheitern`() {
        fx.resolve("llm/selection-review.yaml").writeText(
            "gaps:\n  - {url: \"https://gemspec.gematik.de/docs/gemSpec/gemSpec_Anderes/\", reason: Gegenstelle fehlt.}\n",
        )
        val state = pipeline().run()
        assertEquals("failed", status(state, "discover"))
        assertTrue(
            state.steps
                .first { it.id == "discover" }
                .note!!
                .contains("Lücke 1: steht weder unter selected noch unter excluded"),
        )
        assertEquals("pending", status(state, "fetch"))
    }

    @Test
    fun `leere Auswahl in discover und blockierende Gegenfrage in verify halten an`() {
        fx.resolve("llm/selection.yaml").writeText("selected: []\n")
        assertEquals("waiting_for_human", status(pipeline("a").run(), "discover"))
        fx.resolve("llm/selection.yaml").writeText(Path.of("src/test/resources/dryrun/llm/selection.yaml").readText())
        fx.resolve("llm/verified.yaml").writeText(
            "- {candidate: K-001, verdict: belegt, reason: T., questions: " +
                "[{q: \"Gilt das auch beim TI-Gateway?\", class: entscheidung, blocking: ja}]}\n",
        )
        val state = pipeline("b").run()
        assertEquals("waiting_for_human", status(state, "verify"))
        assertEquals("pending", status(state, "propose"))
        assertEquals("main", sh("git", "rev-parse", "--abbrev-ref", "HEAD"))
    }

    @Test
    fun `fehlende Fixture-Datei lässt den Schritt scheitern, Rest bleibt offen`() {
        fx.resolve("llm/candidates.yaml").deleteExisting()
        val state = pipeline().run()
        assertEquals("failed", state.status)
        assertEquals("failed", status(state, "extract"))
        assertTrue(
            state.steps
                .first { it.id == "extract" }
                .note!!
                .contains("candidates.yaml"),
        )
        assertEquals("pending", status(state, "verify"))
    }

    @Test
    fun `offene Anforderung in extract ist ein Haltepunkt`() {
        fx.resolve("llm/coverage.yaml").writeText("read:\n  - {source: gemSpec_Demo, section: \"4.2\"}\nrejected: []\n")
        val state = pipeline().run()
        assertEquals("waiting_for_human", state.status)
        assertEquals("waiting_for_human", status(state, "extract"))
        assertTrue(
            state.steps
                .first { it.id == "extract" }
                .note!!
                .contains("A_90002"),
        )
        assertEquals("pending", status(state, "verify"))
        assertTrue(repo.resolve("runs/r1/coverage-result.yaml").exists())
    }

    @Test
    fun `ungültiger Entwurf lässt validate scheitern und es entsteht kein Branch`() {
        fx.resolve("llm/data/model/components/demo-kartenterminal.yaml").writeText("id: demo-kartenterminal\nname: x\n")
        val state = pipeline().run()
        assertEquals("failed", status(state, "validate"))
        assertEquals("pending", status(state, "pr"))
        assertEquals("main", sh("git", "branch", "--format=%(refname:short)"))
    }

    @Test
    fun `geänderter Eintrag ohne höhere revision lässt validate scheitern (PR-Modus gegen main)`() {
        val file = "data/model/components/bsp-zugang.yaml"
        val changed = repo.resolve(file).readText().replace("status: bestätigt", "status: offen")
        assertTrue(changed != repo.resolve(file).readText())
        fx.resolve("llm/$file").also { Files.createDirectories(it.parent) }.writeText(changed)
        val state = Pipeline(repo, "r1", fx, schema, today, base = "main").run()
        assertEquals("failed", status(state, "validate"))
        assertTrue(
            state.steps
                .first { it.id == "validate" }
                .note!!
                .contains("revision nicht erhöht"),
        )
        assertEquals("pending", status(state, "pr"))
    }

    @Test
    fun `unbekannte base lässt validate mit Meldung scheitern`() {
        val state = Pipeline(repo, "r1", fx, schema, today, base = "gibt-es-nicht").run()
        assertEquals("failed", status(state, "validate"))
        assertTrue(
            state.steps
                .first { it.id == "validate" }
                .note!!
                .contains("merge-base"),
        )
    }

    /** Legt `gemSpec_Demo` mit dem aktuellen Hash in `data/` ab, sodass `fetch` `unverändert` meldet. */
    private fun unchangedSource() {
        val first = pipeline("r0").run(stopAfter = "fetch")
        assertEquals("done", status(first, "fetch"))
        val sha = Regex("sha256: (\\w+)").find(repo.resolve("runs/r0/sources.yaml").readText())!!.groupValues[1]
        val source = fx.resolve("llm/data/sources/gemSpec_Demo.yaml")
        repo
            .resolve("data/sources")
            .also { Files.createDirectories(it) }
            .resolve("gemSpec_Demo.yaml")
            .writeText(source.readText().replace(Regex("sha256: \".*\""), "sha256: \"$sha\""))
    }

    @Test
    fun `discover wird in spec und korrektur übersprungen und schreibt keinen Katalog`() {
        unchangedSource()
        listOf("spec", "korrektur").forEach { mode ->
            val ids = if (mode == "korrektur") "[gemSpec_Demo]" else "[]"
            auftragFixture(mode, ids = ids, hints = "[gemSpec_Demo]", keywords = "[gemSpec_Demo, DEMO, Demo-Kartenterminal]")
            val state = pipeline("r-$mode").run(stopAfter = "discover")
            assertEquals("done", status(state, "discover"))
            assertEquals("übersprungen: nur Modus neu", note(state, "discover"))
            assertFalse(repo.resolve("runs/r-$mode/catalog.yaml").exists())
        }
    }

    @Test
    fun `Modus spec ohne Quelle in data hält bei fetch an und fragt, ob neu gemeint ist`() {
        repo.resolve("data/sources").toFile().deleteRecursively()
        auftragFixture("spec", keywords = "[]")
        val state = pipeline("r1").run()
        assertEquals("waiting_for_human", status(state, "fetch"))
        assertTrue("oder meinst du neu?" in note(state, "fetch"), note(state, "fetch"))
        assertEquals("pending", status(state, "sections"))
        assertFalse(repo.resolve("runs/r1/sources.yaml").exists())
    }

    /** `auftrag()` fängt korrektur und neu ohne Treffer schon in `discover` ab; darum wird die Entscheidung direkt geprüft. */
    @Test
    fun `ohne betroffene Quelle halten korrektur und spec an, neu endet ohne Ergebnis`() {
        val p = pipeline("r1")
        assertEquals(
            Pipeline.Outcome.Stop("Keine betroffene Quelle: Kennungen im Auftrag prüfen"),
            p.noSourceOutcome("korrektur"),
        )
        assertEquals(
            Pipeline.Outcome.Stop("Keine betroffene Quelle: Quelle im Auftrag prüfen, oder meinst du neu?"),
            p.noSourceOutcome("spec"),
        )
        assertEquals(Pipeline.Outcome.SkipRest("Keine betroffenen Quellen"), p.noSourceOutcome("neu"))
    }

    @Test
    fun `Modus korrektur zerlegt auch unveränderte Quellen`() {
        unchangedSource()
        auftragFixture("korrektur", ids = "[gemSpec_Demo]", hints = "[gemSpec_Demo]")
        val state = pipeline("r1").run(stopAfter = "sections")
        assertEquals("done", status(state, "fetch"))
        assertEquals("done", status(state, "sections"))
        assertTrue(repo.resolve("runs/r1/text/gemSpec_Demo/toc.yaml").exists())
    }

    /** Gültiger Auftrag (siehe `AuftragCheck`), damit der Trockenlauf ihn wie `prepare` annimmt. */
    private fun auftragFixture(
        mode: String,
        ids: String = "[]",
        hints: String = "[]",
        keywords: String = "[Pairing, SICCT, Kartenterminal]",
    ) = fx
        .resolve("llm/auftrag.yaml")
        .writeText("mode: $mode\narea: Demo\nkeywords: $keywords\nsourceHints: $hints\nids: $ids\n")

    /** Quelle, deren Seite in den Fixtures fehlt: `fetch` meldet `unklar`. */
    private fun unreadableSource() {
        val source = fx.resolve("llm/data/sources/gemSpec_Demo.yaml").readText()
        repo
            .resolve("data/sources")
            .also { Files.createDirectories(it) }
            .resolve("gemSpec_Fehlt.yaml")
            .writeText(source.replace("gemSpec_Demo", "gemSpec_Fehlt").replace("factPrefix: DEMO", "factPrefix: FEHLT"))
    }

    @Test
    fun `Modus korrektur gleicht Kandidaten mit dem Bestandsfakt einer unveränderten Quelle ab`() {
        unchangedSource()
        val facts = fx.resolve("llm/data/facts/gemSpec_Demo.yaml").readText()
        repo
            .resolve("data/facts")
            .also { Files.createDirectories(it) }
            .resolve("gemSpec_Demo.yaml")
            .writeText(facts.replace("höchstens einem", "genau einem"))
        sh("git", "add", "data")
        sh("git", "commit", "-q", "-m", "bestand")
        auftragFixture("korrektur", ids = "[F-DEMO-001]", hints = "[gemSpec_Demo]")
        val state = pipeline("r1").run(stopAfter = "propose")
        assertEquals("done", status(state, "propose"))
        val ids = repo.resolve("runs/r1/fact-ids.yaml").readText()
        assertTrue("F-DEMO-001" in ids && "abweichend" in ids, ids)
    }

    @Test
    fun `keine lesbare Quelle wartet auf einen Menschen`() {
        unreadableSource()
        auftragFixture("korrektur", ids = "[gemSpec_Fehlt]", hints = "[gemSpec_Fehlt]")
        val state = pipeline().run()
        assertEquals("waiting_for_human", status(state, "fetch"))
        assertTrue(note(state, "fetch").startsWith("Keine Quelle lesbar"), note(state, "fetch"))
        assertEquals("pending", status(state, "sections"))
    }

    @Test
    fun `Modus korrektur läuft mit der lesbaren Quelle weiter, wenn eine unklar ist`() {
        unchangedSource()
        unreadableSource()
        auftragFixture("korrektur", ids = "[gemSpec_Demo, gemSpec_Fehlt]", hints = "[gemSpec_Demo, gemSpec_Fehlt]")
        val state = pipeline("r1").run(stopAfter = "sections")
        assertEquals("done", status(state, "sections"))
        assertTrue(repo.resolve("runs/r1/text/gemSpec_Demo").exists())
        assertFalse(repo.resolve("runs/r1/text/gemSpec_Fehlt").exists())
    }

    @Test
    fun `ein Auftrag, der nicht zu data passt, scheitert schon in discover`() {
        auftragFixture("korrektur", ids = "[F-GIBTSNICHT-001]", hints = "[gemSpec_Demo]")
        val unknownId = pipeline("r1").run()
        assertEquals("failed", status(unknownId, "discover"))
        assertTrue("F-GIBTSNICHT-001 gibt es in data/ nicht" in note(unknownId, "discover"), note(unknownId, "discover"))
        assertEquals("pending", status(unknownId, "fetch"))

        auftragFixture("spec", hints = "[gemSpec_Gibtsnicht]")
        val unknownSource = pipeline("r2").run()
        assertEquals("failed", status(unknownSource, "discover"))
        assertTrue("trifft keine Quelle in data/" in note(unknownSource, "discover"), note(unknownSource, "discover"))
    }

    @Test
    fun `Modus spec mit unveränderten Quellen endet ohne PR (Abbruch ohne Ergebnis)`() {
        unchangedSource()
        auftragFixture("spec", hints = "[gemSpec_Demo]", keywords = "[gemSpec_Demo, DEMO, Demo-Kartenterminal]")
        val state = pipeline("r1").run()
        assertEquals("done", state.status)
        assertEquals("done", status(state, "fetch"))
        assertTrue(state.steps.last().status == "skipped" && status(state, "extract") == "skipped")
        assertTrue(
            state.steps
                .first { it.id == "fetch" }
                .note!!
                .contains("unverändert"),
        )
        assertFalse(repo.resolve("runs/r1/pr-body.md").exists())
        assertEquals("main", sh("git", "branch", "--format=%(refname:short)"))
    }

    private fun note(
        state: RunState,
        step: String,
    ) = state.steps
        .first { it.id == step }
        .note
        .orEmpty()

    private fun fixture(
        name: String,
        old: String,
        new: String,
    ) = fx.resolve("llm/$name").let {
        assertTrue(old in it.readText(), "llm/$name enthält '$old' nicht")
        it.writeText(it.readText().replace(old, new))
    }

    @Test
    fun `Trockenlauf durchläuft review bis abnahme und zeigt es in latest json`() {
        val state = pipeline().run(auftrag = "Demo-Kartenterminal aufnehmen")
        val latest = jacksonObjectMapper().readValue<RunState>(repo.resolve("runs/latest.json").toFile())
        assertEquals(state, latest)
        assertEquals(
            listOf("review" to "done", "fix" to "done", "abnahme" to "waiting_for_human"),
            latest.steps.takeLast(3).map { it.id to it.status },
        )
        assertEquals("1 Befunde, alle Sichten beantwortet", note(latest, "review"))
        assertEquals("1 Befunde behoben oder widerlegt", note(latest, "fix"))
        assertEquals("abgenommen, Merge nach menschlicher Freigabe", note(latest, "abnahme"))
        assertTrue(repo.resolve("review/1.yaml").readText().contains("status: behoben"), "Stand nach fix")
        assertTrue(repo.resolve("runs/r1/review-stand.yaml").readText().contains("status: offen"), "Fixpunkt bleibt der Stand vor fix")
        assertEquals("https://github.com/example/ti-regelwerk/pull/1", latest.pr)
        val input = repo.resolve("runs/r1/review-input.yaml").readText()
        // Der Trockenlauf-Repo hat kein origin/main, die Basis ist der Stand vor `pr`; neue Dateien, Modus neu: nichts zu melden.
        val machine =
            listOf("data/facts/gemSpec_Demo.yaml", "data/model/components/demo-kartenterminal.yaml", "data/sources/gemSpec_Demo.yaml")
        assertEquals(
            "pr: 1\nart: neu\nchanged:\n" + machine.joinToString("") { "- $it\n" } + "maschinell:\n" +
                machine.joinToString(
                    "",
                ) { "- eintrag: $it\n  antworten:\n    \"11\": nicht betroffen\n    \"12\": nicht betroffen\n  befunde: []\n" },
            input,
        )
    }

    @Test
    fun `ohne PR-URL in der Fixture oder mit ungültiger scheitert der Schritt pr`() {
        // Fehlt die URL, bleibt kein Branch zurück.
        fx.resolve("llm/pr.yaml").writeText("anderes: x\n")
        assertEquals("llm/pr.yaml: url fehlt", note(pipeline("a").run(), "pr"))
        assertEquals("main", sh("git", "branch", "--show-current"))
        fx.resolve("llm/pr.yaml").writeText("url: https://example.org/pull/1\n")
        switchToNewRepo("repo2")
        val state = pipeline("b").run()
        assertEquals("failed", status(state, "pr"))
        assertTrue("Ungültige PR-URL" in note(state, "pr"), note(state, "pr"))
        fx.resolve("llm/pr.yaml").deleteExisting()
        switchToNewRepo("repo3")
        val missing = pipeline("c").run()
        assertEquals("failed", status(missing, "pr"))
        assertEquals("Fixture llm/pr.yaml fehlt", note(missing, "pr"))
    }

    @Test
    fun `mit stop-after pr hält der Lauf vor dem Review-Ablauf`() {
        val state = pipeline().run(stopAfter = "pr")
        assertEquals("done", status(state, "pr"), note(state, "pr"))
        assertEquals(
            listOf("skipped", "skipped", "skipped"),
            listOf("review", "fix", "abnahme").map {
                status(state, it)
            },
        )
        assertEquals("done", state.status)
        assertFalse(repo.resolve("review").exists())
        assertFalse(repo.resolve("runs/r1/review-input.yaml").exists())
    }

    @Test
    fun `widerlegter Befund gilt nach fix als erledigt`() {
        fixture("review-fix.yaml", "status: behoben", "status: widerlegt")
        assertEquals("1 Befunde behoben oder widerlegt", note(pipeline().run(), "fix"))
    }

    @Test
    fun `geänderte Befundliste hat Vorrang vor offenem Befund`() {
        fixture("review-fix.yaml", "schwere: niedrig", "schwere: mittel")
        val state = pipeline().run()
        assertEquals("waiting_for_human", status(state, "fix"))
        assertTrue(note(state, "fix").startsWith("Befundliste über status und nachweis hinaus geändert: B-01"), note(state, "fix"))
    }

    @Test
    fun `geänderter Kopf der Befundliste nach fix ist ein Haltepunkt`() {
        fixture("review-fix.yaml", "art: neu", "art: korrektur")
        val state = pipeline().run()
        assertEquals("waiting_for_human", status(state, "fix"))
        assertEquals("Befundliste über status und nachweis hinaus geändert: art", note(state, "fix"))
    }

    @Test
    fun `Befundliste nach fix mit anderer PR-Nummer lässt fix scheitern`() {
        fixture("review-fix.yaml", "pr: 1", "pr: 2")
        val state = pipeline().run()
        assertEquals("failed", status(state, "fix"))
        assertTrue("pr 2 weicht von 1 ab" in note(state, "fix"), note(state, "fix"))
        assertFalse(repo.resolve("review/2.yaml").exists())
    }

    @Test
    fun `abgenommen mit einer Zeile nein gilt als abgelehnt`() {
        fixture("abnahme.yaml", "2: ja", "2: nein")
        assertEquals("abgelehnt, Zeilen 2", note(pipeline().run(), "abnahme"))
    }

    @Test
    fun `abgelehnt ohne Zeile nein lässt die Abnahme scheitern`() {
        fixture("abnahme.yaml", "ergebnis: abgenommen", "ergebnis: abgelehnt")
        val state = pipeline().run()
        assertEquals("failed", status(state, "abnahme"))
        assertTrue("keine Zeile nein" in note(state, "abnahme"), note(state, "abnahme"))
    }

    @Test
    fun `Abnahme ohne zeilen lässt den Schritt scheitern`() {
        fx.resolve("llm/abnahme.yaml").writeText("ergebnis: abgenommen\n")
        val state = pipeline().run()
        assertEquals("failed", status(state, "abnahme"))
        assertTrue("zeilen fehlt" in note(state, "abnahme"), note(state, "abnahme"))
    }

    @Test
    fun `ungültiges review-answer lässt review scheitern und schreibt keine Befundliste`() {
        fixture(
            "review-answer.yaml",
            "\"14\": ok\n  - eintrag: data/model",
            "\"14\": ok\n  - eintrag: data/x.yaml\n    antworten: {}\n  - eintrag: data/model",
        )
        val state = pipeline().run()
        assertEquals("failed", status(state, "review"))
        assertTrue("data/x.yaml: ist keine geänderte Datei" in note(state, "review"), note(state, "review"))
        assertEquals("pending", status(state, "fix"))
        assertFalse(repo.resolve("review").exists())
        assertFalse(repo.resolve("runs/r1/review-stand.yaml").exists())
    }

    @Test
    fun `fehlendes review-answer lässt review scheitern`() {
        fx.resolve("llm/review-answer.yaml").deleteExisting()
        val state = pipeline().run()
        assertEquals("failed", status(state, "review"))
        assertEquals("Fixture llm/review-answer.yaml fehlt", note(state, "review"))
    }

    @Test
    fun `Befundliste nach fix ohne Zahl als pr lässt fix scheitern und schreibt nichts außerhalb von review`() {
        fixture("review-fix.yaml", "pr: 1", "pr: ../../x")
        val state = pipeline().run()
        assertEquals("failed", status(state, "fix"))
        assertTrue("pr ../../x weicht von 1 ab" in note(state, "fix"), note(state, "fix"))
        assertFalse(repo.parent.resolve("x.yaml").exists())
        assertFalse(repo.resolve("x.yaml").exists())
        assertEquals(listOf("1.yaml"), Files.list(repo.resolve("review")).use { s -> s.map { it.fileName.toString() }.toList() })
        assertTrue(repo.resolve("review/1.yaml").readText().contains("status: offen"), "Befundliste unverändert")
    }

    @Test
    fun `review-fix ohne pr, mit ungültiger Liste oder nach stop-after review`() {
        val original = fx.resolve("llm/review-fix.yaml").readText()
        fx.resolve("llm/review-fix.yaml").writeText(original.replace("pr: 1\n", ""))
        assertEquals("Befundliste llm/review-fix.yaml: pr fehlt", note(pipeline().run(), "fix"))

        switchToNewRepo("repo2")
        fx.resolve("llm/review-fix.yaml").writeText(original.replace("    fix:", "    xfix:"))
        val state = pipeline("b").run()
        assertEquals("failed", status(state, "fix"))
        assertTrue(note(state, "fix").startsWith("Befundliste:"), note(state, "fix"))
        assertTrue(repo.resolve("review/1.yaml").readText().contains("xfix:"), "ungültige Liste bleibt zur Ansicht liegen")

        switchToNewRepo("repo3")
        val stopped = pipeline("c").run(stopAfter = "review")
        assertEquals("skipped", status(stopped, "fix"))
        assertTrue(repo.resolve("review/1.yaml").readText().contains("status: offen"))
    }

    @Test
    fun `ein zweiter Trockenlauf im selben Repo scheitert schon in discover und lässt die Befundliste unverändert`() {
        pipeline("r1").run(auftrag = "Demo-Kartenterminal aufnehmen")
        val list = repo.resolve("review/1.yaml").readText()
        val second = pipeline("r2").run(auftrag = "Demo-Kartenterminal aufnehmen")
        assertEquals("failed", status(second, "discover"))
        assertTrue("ist schon in data/" in note(second, "discover"), note(second, "discover"))
        assertEquals("pending", status(second, "review"))
        assertEquals(list, repo.resolve("review/1.yaml").readText())
    }

    @Test
    fun `Dateien in review vor dem Lauf lassen den Schritt review scheitern`() {
        val foreign =
            "pr: 9\ntyp: daten\nart: neu\nsichten:\n" +
                listOf("belege", "einheitlichkeit", "vollstaendigkeit", "aenderungsart", "llm")
                    .joinToString("") { "  - {sicht: $it, ergebnis: geprueft}\n" } + "befunde: []\n"
        // `validate` liest das Schema aus dem Repo und prüft schon jede Liste in review/: Nur eine gültige fremde Liste kommt bis `review`.
        copy(schema, repo.resolve("schema"))
        repo.resolve("review").createDirectories()
        repo.resolve("review/9.yaml").writeText(foreign)
        val state = pipeline().run(auftrag = "Demo-Kartenterminal aufnehmen")
        assertEquals("failed", status(state, "review"))
        assertEquals("review/ enthält schon Dateien: Trockenlauf in einem frischen Repo ausführen", note(state, "review"))
        assertEquals(foreign, repo.resolve("review/9.yaml").readText())
    }

    @Test
    fun `offener Befund nach fix ist ein Haltepunkt`() {
        fixture(
            "review-fix.yaml",
            "status: behoben\n    nachweis: data/model/components/demo-kartenterminal.yaml",
            "status: offen\n    nachweis: null",
        )
        val state = pipeline().run()
        assertEquals("waiting_for_human", status(state, "fix"))
        assertEquals("1 Befunde offen", note(state, "fix"))
        assertEquals("pending", status(state, "abnahme"))
    }

    @Test
    fun `abgelehnte Abnahme nennt die Zeilen`() {
        fx.resolve("llm/abnahme.yaml").writeText(
            "zeilen: {1: ja, 2: nein, 3: ja, 4: ja, 5: ja, 6: ja, 7: ja, 8: nein}\nergebnis: abgelehnt\npunkte:\n  - {zeile: 2, grund: x}\n  - {zeile: 8, grund: y}\n",
        )
        val state = pipeline().run()
        assertEquals("waiting_for_human", state.status)
        assertEquals("abgelehnt, Zeilen 2, 8", note(state, "abnahme"))
    }

    @Test
    fun `unbekanntes stop-after und fehlende Optionen werden abgelehnt`() {
        assertThrows<IllegalArgumentException> { pipeline().run(stopAfter = "gibt-es-nicht") }
        val err = ByteArrayOutputStream()
        val code =
            run(listOf("dry-run", "--run", "r1", "--fixtures", fx.toString()), PrintStream(ByteArrayOutputStream()), PrintStream(err))
        assertEquals(2, code)
        assertTrue(err.toString().contains("--root fehlt"))
    }

    @Test
    fun `Befehl dry-run druckt je Schritt den Status`() {
        val out = ByteArrayOutputStream()
        val code =
            run(
                listOf("dry-run", "--run", "r1", "--fixtures", fx.toString(), "--root", repo.toString(), "--stop-after", "fetch"),
                PrintStream(out),
                PrintStream(ByteArrayOutputStream()),
            )
        assertEquals(0, code)
        assertTrue(
            out.toString().contains("discover: done") &&
                out.toString().contains("fetch: done") &&
                out.toString().contains("Gesamtstatus: done"),
        )
    }

    /** Issue #41: Gleiche Eingabe ergibt in zwei getrennten Läufen dieselben Lauf-Dateien und denselben Entwurf in data/. */
    @Test
    fun `zwei Trockenläufe mit gleicher Eingabe ergeben dieselben Dateien`() {
        // state.json (Zeiten) und review-commit.txt (echter Commit-Hash des Trockenlauf-Repos) hängen von der Uhr ab.
        fun files(root: Path): Map<String, String> {
            Pipeline(root, "r1", fx, schema, today).run(auftrag = "Demo-Kartenterminal aufnehmen")
            // Der Hash selbst fällt aus dem Vergleich, dass er in beiden Läufen entsteht und echt ist, nicht.
            assertTrue(root.resolve("runs/r1/review-commit.txt").readText().matches(Regex("[0-9a-f]{40}\n")), "review-commit.txt in $root")
            return listOf("runs/r1", "data", "review")
                .flatMap { sub ->
                    Files.walk(root.resolve(sub)).use { s -> s.filter { Files.isRegularFile(it) }.toList() }
                }.filter { it.fileName.toString() !in setOf("state.json", "review-commit.txt") }
                .associate { root.relativize(it).toString() to it.readText() }
        }
        val first = files(repo)
        switchToNewRepo("repo2")
        val second = files(repo)
        assertEquals(first.keys.sorted(), second.keys.sorted())
        assertTrue(first.keys.size > 20, "zu wenige Dateien: ${first.keys}")
        first.keys.sorted().forEach { assertEquals(first[it], second[it], "$it weicht ab") }
    }

    @Test
    fun `Prüfmeldungen stehen einzeilig in der Notiz, eine Kürzung nennt ihre Anzahl`() {
        fx.resolve("llm/verified.yaml").writeText("- {candidate: K-001, verdict: belegt}\n- {candidate: K-X}\n")
        val short = pipeline("a").run().steps.first { it.id == "verify" }
        assertEquals("failed", short.status)
        assertTrue("reason fehlt" in short.note!! && "; verified.yaml: K-X" in short.note!!, short.note)

        fx.resolve("llm/verified.yaml").writeText((1..20).joinToString("") { "- {candidate: K-$it}\n" })
        switchToNewRepo("zweites")
        val long =
            pipeline("b")
                .run()
                .steps
                .first { it.id == "verify" }
                .note!!
        assertTrue(long.length <= 300 && Regex("""\(gekürzt, Meldungen: \d+\)$""").containsMatchIn(long), long)
    }
}
