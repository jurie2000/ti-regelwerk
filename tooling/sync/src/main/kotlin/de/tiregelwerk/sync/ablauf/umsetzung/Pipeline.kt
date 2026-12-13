package de.tiregelwerk.sync.ablauf.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.ablauf.pruefung.CheckStep
import de.tiregelwerk.sync.ablauf.pruefung.RunCheck
import de.tiregelwerk.sync.discover.pruefung.SELECTION_REVIEW
import de.tiregelwerk.sync.discover.pruefung.auswahl
import de.tiregelwerk.sync.discover.umsetzung.Discover
import de.tiregelwerk.sync.discover.umsetzung.Discoverer
import de.tiregelwerk.sync.extract.pruefung.Coverage
import de.tiregelwerk.sync.fetch.umsetzung.Fetch
import de.tiregelwerk.sync.gemeinsam.pruefung.UNPRINTABLE
import de.tiregelwerk.sync.gemeinsam.pruefung.auftrag
import de.tiregelwerk.sync.gemeinsam.pruefung.requireCheck
import de.tiregelwerk.sync.gemeinsam.umsetzung.Fetcher
import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import de.tiregelwerk.sync.gemeinsam.umsetzung.ProcResult
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.listAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunState
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunStateStore
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import de.tiregelwerk.sync.pr.umsetzung.Pr
import de.tiregelwerk.sync.propose.umsetzung.AssignIds
import de.tiregelwerk.sync.review.umsetzung.ReviewFiles
import de.tiregelwerk.sync.review.umsetzung.ReviewInput
import de.tiregelwerk.sync.review.umsetzung.ReviewList
import de.tiregelwerk.sync.sections.umsetzung.SectionsRunner
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourceResult
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourcesChecker
import de.tiregelwerk.sync.verify.umsetzung.Locate
import de.tiregelwerk.validate.GitException
import de.tiregelwerk.validate.Review
import de.tiregelwerk.validate.Severity
import de.tiregelwerk.validate.findings
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDate

/**
 * Trockenlauf des Pflege-Ablaufs ohne Netz und ohne LLM.
 * Die Werkzeugschritte laufen echt (Quellen aus [fixtures]`/quellen`, Abruf nur für erlaubte Hosts); die LLM-Schritte
 * (Auftrag, Auswahl, Kandidaten, Urteile, Entwurf, Befundliste, Abnahme) werden durch Dateien aus
 * [fixtures]`/llm` ersetzt. `gh` ist gesperrt: Es entsteht nur ein lokaler Branch, die PR-URL kommt aus `llm/pr.yaml`.
 * `review` geht wie der echte Lauf über `agent-input`, `check --step review` und `review-list`, die Antwort des `pruefer`
 * liefert `llm/review-answer.yaml` (im echten Lauf schreibt der `pruefer` sie nach `runs/<Lauf-ID>/review-answer.yaml`); die Befundliste liegt wie dort unter `review/<pr>.yaml`. `review-list` überschreibt
 * nichts: Ein zweiter Trockenlauf braucht ein frisches Repo (`discover` lehnt eine schon aufgenommene Quelle ab, `pr` den vorhandenen Branch). Jeder Schritt meldet seinen Status über `run-state`.
 */
class Pipeline(
    private val root: Path,
    private val runId: String,
    private val fixtures: Path,
    private val schemaDir: Path = root.resolve("schema"),
    private val today: LocalDate = LocalDate.now(),
    /** Git-Stand für den PR-Modus des Validators in `validate`; `null` (Standard, auch im CLI `dry-run`) lässt ihn aus. Den echten Lauf macht die Hauptsitzung mit `--base origin/main`. */
    private val base: String? = null,
) {
    internal sealed interface Outcome {
        data class Done(
            val note: String? = null,
        ) : Outcome

        /** Haltepunkt: Schritt auf `waiting_for_human`, danach nichts mehr. */
        data class Stop(
            val note: String,
        ) : Outcome

        /** Abbruch ohne Ergebnis (4.3): Schritt fertig, Rest übersprungen. */
        data class SkipRest(
            val note: String,
        ) : Outcome
    }

    private val site = fixtures.resolve("quellen")
    private val llm = fixtures.resolve("llm")
    private val dir = RunFiles.runDir(root, runId)
    private val store = RunStateStore(root)

    /** Stand vor dem Schritt `pr`: die Basis, gegen die `review` die geänderten Dateien bestimmt. */
    private var prBase: String? = null

    /** Führt die Schritte der Reihe nach aus; mit [stopAfter] nach diesem Schritt anhalten, der Rest ist dann `skipped`. Liefert den Endstand. */
    fun run(
        stopAfter: String? = null,
        auftrag: String = "",
    ): RunState {
        require(stopAfter == null || stopAfter in RunState.STEPS) { "Unbekannter Schritt für --stop-after: $stopAfter" }
        var state: RunState? = null
        var skipping = false
        for (step in RunState.STEPS) {
            if (skipping) {
                state = store.update(runId, step, "skipped", auftrag = auftrag)
                continue
            }
            store.update(runId, step, "running", auftrag = auftrag)
            val outcome =
                try {
                    exec(step)
                } catch (e: IllegalArgumentException) {
                    return store.update(runId, step, "failed", note = note(e))
                } catch (e: IOException) {
                    return store.update(runId, step, "failed", note = note(e))
                }
            when (outcome) {
                is Outcome.Done -> state = store.update(runId, step, "done", note = outcome.note)
                is Outcome.Stop -> return store.update(runId, step, "waiting_for_human", note = outcome.note.take(300))
                is Outcome.SkipRest -> {
                    state = store.update(runId, step, "done", note = outcome.note)
                    skipping = true
                }
            }
            if (step == stopAfter) return store.update(runId, step, "done", skipRest = true)
        }
        return state!!
    }

    /** Eine Notiz ist eine Zeile; mehrere Meldungen werden verbunden, eine Kürzung nennt ihre Anzahl. */
    private fun note(e: Exception): String? {
        val lines = e.message?.lines()?.map { it.replace(UNPRINTABLE, " ") } ?: return null
        val text = lines.joinToString("; ")
        if (text.length <= MAX_NOTE) return text
        val suffix = " … (gekürzt, Meldungen: ${lines.size})"
        return text.take(MAX_NOTE - suffix.length) + suffix
    }

    private fun exec(step: String): Outcome =
        when (step) {
            "discover" -> discover()
            "fetch" -> fetch()
            "sections" ->
                Outcome.Done(
                    SectionsRunner.run(root, runId, Fetcher(fixtures = site)).entries.joinToString { "${it.key}: ${it.value}" },
                )
            "extract" -> extract()
            "verify" -> verify()
            "propose" -> propose()
            "validate" -> validate()
            "pr" -> pr()
            "review" -> review()
            "fix" -> fix()
            "abnahme" -> abnahme()
            else -> throw IllegalArgumentException("Unbekannter Schritt: $step")
        }

    private fun discover(): Outcome {
        copy(RunFiles.AUFTRAG)
        requireCheck(root, runId) { auftrag() }
        val rules = fixtures.resolve("rules/discover.yaml").takeIf { Files.exists(it) } ?: root.resolve("rules/discover.yaml")
        val discoverer = Discoverer(Fetcher(fixtures = site))
        val catalog = Discover.run(root, runId, discoverer, rules) ?: return Outcome.Done("übersprungen: nur Modus neu")
        val selected = fixtureTree("selection.yaml")["selected"]
        if (selected == null || selected.isEmpty) return Outcome.Stop("Kein passendes Dokument im Katalog")
        copy(SELECTION_REVIEW)
        requireCheck(root, runId) { auswahl() }
        val gaps = RunFiles.yaml.readTree(dir.resolve(SELECTION_REVIEW).toFile())["gaps"].size()
        return Outcome.Done("${catalog.size} Dokumente, ${selected.size()} gewählt, $gaps Lücken")
    }

    private fun fetch(): Outcome {
        val r = Fetch.run(root, runId, SourcesChecker(fixtures = site))
        return if (r.nothingAffected) noSourceOutcome(r.scope.mode) else fetched(requireNotNull(r.sources))
    }

    /** Haltepunkt von `fetch`, wenn `scope` keine betroffene Quelle fand (Playbook, Schritt `fetch`). */
    internal fun noSourceOutcome(mode: String): Outcome =
        when (mode) {
            "korrektur" -> Outcome.Stop("Keine betroffene Quelle: Kennungen im Auftrag prüfen")
            "spec" -> Outcome.Stop("Keine betroffene Quelle: Quelle im Auftrag prüfen, oder meinst du neu?")
            else -> Outcome.SkipRest("Keine betroffenen Quellen")
        }

    private fun fetched(results: List<SourceResult>): Outcome {
        val unchanged = results.count { it.status == "unverändert" }
        val usable = results.count { it.status in SectionsRunner.processed(mode()) }
        return when {
            usable == 0 && unchanged > 0 && results.none { it.status == "unklar" } -> Outcome.SkipRest("Alle Quellen unverändert")
            usable == 0 -> Outcome.Stop("Keine Quelle lesbar: ${results.joinToString { "${it.id} ${it.status}" }}")
            else -> Outcome.Done(results.joinToString { "${it.id} ${it.status}" })
        }
    }

    private fun extract(): Outcome {
        val tree = fixtureTree("candidates.yaml")
        val list = tree.listAt("candidates")
        if (list.isNullOrEmpty()) return Outcome.SkipRest("Keine Kandidaten")
        copy("coverage.yaml")
        val c = Coverage.run(root, runId)
        return if (c.violations.isEmpty()) {
            Outcome.Done("${list.size} Kandidaten, Abdeckung vollständig")
        } else {
            Outcome.Stop("Abdeckung: ${c.violations.joinToString("; ")}")
        }
    }

    private fun verify(): Outcome {
        val located = Locate.run(root, runId)
        AgentInput.run(root, runId, Agent.GEGENPRUEFER)
        val tree = fixtureTree("verified.yaml")
        RunCheck.requireValid(root, runId, CheckStep.VERIFY)
        val items = tree.listAt("verified").orEmpty()
        val blocked =
            items.filter { v ->
                v["verdict"]?.asText() == "widersprüchlich" ||
                    v["questions"]?.any { it["blocking"]?.asText() in setOf("ja", "true") } == true
            }
        if (blocked.isNotEmpty()) return Outcome.Stop("Haltepunkt bei ${blocked.joinToString { it["candidate"].asText() }}")
        val found = located.count { it.status == "gefunden" }
        return Outcome.Done("$found gefunden, ${located.size - found} nicht auffindbar")
    }

    private fun propose(): Outcome {
        val ids = AssignIds.run(root, runId)
        copyTree(llm.resolve("data"), root.resolve("data"))
        copy("proposal.md")
        return Outcome.Done("Entwurf aus Fixture übernommen, ${ids.ids.size} Fakt-IDs vergeben")
    }

    private fun validate(): Outcome {
        // Ein unbekannter Git-Stand ist ein Fehler des Schritts, kein Absturz.
        val all =
            try {
                findings(root, base, schemaDir, today)
            } catch (e: GitException) {
                throw IOException(e.message, e)
            }
        val errors = all.filter { it.severity == Severity.ERROR }
        require(errors.isEmpty()) { "Validator: ${errors.size} Fehler, erster: ${errors.first()}" }
        return Outcome.Done(
            "Validator ohne Fehler${if (base == null) "" else ", PR-Modus gegen $base"} (./gradlew check läuft im Trockenlauf nicht)",
        )
    }

    private fun pr(): Outcome {
        // Ohne gh gibt es keine URL; die PR-Nummer braucht der Schritt `review` aus state.json. Zuerst lesen: Fehlt sie,
        // soll kein Branch zurückbleiben.
        val url = requireNotNull(fixtureTree("pr.yaml")["url"]?.asText()) { "llm/pr.yaml: url fehlt" }
        prBase = Git(NoGhRunner, "Trockenlauf").ok(root, "rev-parse", "HEAD")
        val r = Pr.run(root, runId, NoGhRunner, today)
        store.update(runId, "pr", "running", pr = url)
        return Outcome.Done(r.url ?: "${r.branch} (lokal): ${r.note}")
    }

    private fun review(): Outcome {
        // Basis ist der Stand vor dem `pr`-Schritt (`origin/main` gibt es hier nicht).
        val base = requireNotNull(prBase) { "Trockenlauf: Schritt pr ist nicht gelaufen, die Basis fehlt" }
        // Fremde Listen würde `Review.check` mitprüfen; `review-list` überschreibt nichts.
        require(!Files.isDirectory(root.resolve("review")) || Files.list(root.resolve("review")).use { it.findFirst().isEmpty }) {
            "review/ enthält schon Dateien: Trockenlauf in einem frischen Repo ausführen"
        }
        AgentInput.run(root, runId, Agent.PRUEFER, runner = NoGhRunner, base = base)
        copy(ReviewFiles.ANSWER)
        val r = ReviewList.list(root, runId)
        requireValidReviewList()
        return Outcome.Done("${r.findings} Befunde, alle Sichten beantwortet")
    }

    /** Befundliste bleibt bis auf `status` und `nachweis` wie im Review (`rules/abnahme.md`, Zeile 2); keiner darf offen bleiben. */
    private fun fix(): Outcome {
        val pr = ReviewInput.pr(dir).toString()
        val target = root.resolve("review/$pr.yaml")
        // Fixpunkt ist die Kopie aus `review-list`, nicht die Liste selbst: Sie wird gleich ersetzt.
        val before = RunFiles.yaml.readTree(dir.resolve(ReviewFiles.STAND).toFile())
        val after = fixtureTree("review-fix.yaml")
        val fixPr = after["pr"]?.asText().orEmpty()
        require(fixPr.isNotEmpty()) { "Befundliste llm/review-fix.yaml: pr fehlt" }
        require(fixPr == pr) { "Befundliste llm/review-fix.yaml: pr $fixPr weicht von $pr ab" }
        // Eine ungültige Liste bricht den Schritt ab und bleibt zur Ansicht liegen.
        Files.move(dir.resolve("review-fix.yaml"), target, StandardCopyOption.REPLACE_EXISTING)
        requireValidReviewList()
        return fixOutcome(Review.changes(before, after), Review.openCount(after), Review.findings(after).size())
    }

    private fun fixOutcome(
        changed: List<String>,
        open: Int,
        total: Int,
    ): Outcome =
        when {
            changed.isNotEmpty() -> Outcome.Stop("Befundliste über status und nachweis hinaus geändert: ${changed.joinToString()}")
            open > 0 -> Outcome.Stop("$open Befunde offen")
            else -> Outcome.Done("$total Befunde behoben oder widerlegt")
        }

    /** Das Ergebnis folgt aus den Zeilen der Checkliste: abgenommen nur, wenn alle `ja` sind. Immer Haltepunkt, Merge nach menschlicher Freigabe. */
    private fun abnahme(): Outcome {
        val tree = fixtureTree("abnahme.yaml")
        val lines = tree["zeilen"]
        require(lines != null && lines.isObject && !lines.isEmpty) { "llm/abnahme.yaml: zeilen fehlt" }
        val no = lines.properties().filter { it.value.asText() != "ja" }.map { it.key }
        val accepted = tree["ergebnis"]?.asText() == "abgenommen"
        require(accepted || no.isNotEmpty()) { "llm/abnahme.yaml: abgelehnt, aber keine Zeile nein" }
        return if (accepted &&
            no.isEmpty()
        ) {
            Outcome.Stop("abgenommen, Merge nach menschlicher Freigabe")
        } else {
            Outcome.Stop("abgelehnt, Zeilen ${no.joinToString()}")
        }
    }

    private fun requireValidReviewList() {
        val errors = Review.check(root, schemaDir)
        require(errors.isEmpty()) { "Befundliste: ${errors.size} Fehler, erster: ${errors.first()}" }
    }

    /** Kopiert die Fixture [name] in den Lauf und liest sie. */
    private fun fixtureTree(name: String): JsonNode {
        copy(name)
        return RunFiles.yaml.readTree(dir.resolve(name).toFile())
    }

    private fun mode() = RunFiles.yaml.readTree(dir.resolve(RunFiles.AUFTRAG).toFile())["mode"].asText()

    private fun copy(name: String) {
        val from = llm.resolve(name)
        if (!Files.isRegularFile(from)) throw IOException("Fixture llm/$name fehlt")
        Files.createDirectories(dir)
        Files.copy(from, dir.resolve(name), StandardCopyOption.REPLACE_EXISTING)
    }

    private fun copyTree(
        from: Path,
        to: Path,
    ) {
        if (!Files.isDirectory(from)) throw IOException("Fixture llm/data fehlt")
        Files.walk(from).use { stream ->
            stream.filter { Files.isRegularFile(it) }.forEach {
                val target = to.resolve(from.relativize(it).toString())
                Files.createDirectories(target.parent)
                Files.copy(it, target, StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }

    private companion object {
        const val MAX_NOTE = 300
    }

    /** `git` läuft echt, `gh` ist gesperrt: Der Trockenlauf pusht nie und erstellt nie einen PR. */
    private object NoGhRunner : Runner {
        override fun run(
            dir: Path,
            cmd: List<String>,
        ): ProcResult = if (cmd[0] == "gh") throw IOException("Trockenlauf: gh gesperrt") else SystemRunner.run(dir, cmd)
    }
}
