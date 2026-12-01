package de.tiregelwerk.sync

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.validate.Review
import de.tiregelwerk.validate.Severity
import de.tiregelwerk.validate.Validator
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDate

/**
 * Trockenlauf des Pflege-Ablaufs (docs/001-pflege.md, Abschnitt 4 und 8) ohne Netz und ohne LLM.
 * Die Werkzeugschritte laufen echt (Quellen aus [fixtures]`/quellen`, Abruf nur für erlaubte Hosts); die LLM-Schritte
 * (Auftrag, Auswahl, Kandidaten, Urteile, Entwurf, Befundliste, Nachprüfung, Abnahme) werden durch Dateien aus
 * [fixtures]`/llm` ersetzt. `gh` ist gesperrt: Es entsteht nur ein lokaler Branch; die Befundliste des Review-Ablaufs
 * liegt deshalb unter `runs/<id>/review/<pr>.yaml` statt im PR-Branch. Jeder Schritt meldet seinen Status über `run-state`.
 */
class Pipeline(
    private val root: Path,
    private val runId: String,
    private val fixtures: Path,
    private val schemaDir: Path = root.resolve("schema"),
    private val today: LocalDate = LocalDate.now(),
) {
    private sealed interface Outcome {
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

    /** Führt die Schritte der Reihe nach aus; mit [stopAfter] nach diesem Schritt anhalten. Liefert den Endstand. */
    fun run(
        stopAfter: String? = null,
        auftrag: String = "",
    ): RunState {
        require(stopAfter == null || stopAfter in RunState.STEPS) { "Unbekannter Schritt für --stop-after: $stopAfter" }
        var state: RunState? = null
        var skipping = false
        for ((i, step) in RunState.STEPS.withIndex()) {
            if (skipping) {
                state = store.update(runId, step, "skipped", auftrag = auftrag)
                continue
            }
            store.update(runId, step, "running", auftrag = auftrag)
            val outcome =
                try {
                    exec(step)
                } catch (e: IllegalArgumentException) {
                    return store.update(runId, step, "failed", note = e.message?.take(300))
                } catch (e: IOException) {
                    return store.update(runId, step, "failed", note = e.message?.take(300))
                }
            when (outcome) {
                is Outcome.Done -> state = store.update(runId, step, "done", note = outcome.note)
                is Outcome.Stop -> return store.update(runId, step, "waiting_for_human", note = outcome.note.take(300))
                is Outcome.SkipRest -> {
                    state = store.update(runId, step, "done", note = outcome.note)
                    skipping = true
                }
            }
            if (step == stopAfter && i < RunState.STEPS.lastIndex) return state
        }
        return state!!
    }

    private fun exec(step: String): Outcome =
        when (step) {
            "triage" -> {
                copy("triage.yaml")
                val question = RunFiles.yaml.readTree(dir.resolve("triage.yaml").toFile())["question"]
                if (question != null && !question.isNull) Outcome.Stop("Frage: ${question.asText()}") else Outcome.Done(mode())
            }
            "discover" -> {
                val rules = fixtures.resolve("rules/discover.yaml").takeIf { Files.exists(it) } ?: root.resolve("rules/discover.yaml")
                val catalog = Discover.run(root, runId, Discoverer(Fetcher(fixtures = site)), rules)
                if (mode() != "neu") {
                    Outcome.Done("${catalog.size} Dokumente im Katalog")
                } else {
                    copy("selection.yaml")
                    val selected = RunFiles.yaml.readTree(dir.resolve("selection.yaml").toFile())["selected"]
                    if (selected == null ||
                        selected.isEmpty
                    ) {
                        Outcome.Stop("Kein passendes Dokument im Katalog")
                    } else {
                        Outcome.Done("${catalog.size} Dokumente, ${selected.size()} gewählt")
                    }
                }
            }
            "scope" -> {
                val r = Scope.run(root, runId)
                if (r.sources.isEmpty()) {
                    Outcome.SkipRest(
                        "Keine betroffenen Quellen",
                    )
                } else {
                    Outcome.Done("${r.sources.size} Quellen, ${r.entries.size} Einträge")
                }
            }
            "sources-check" -> {
                val results = SourcesCheck.run(root, runId, SourcesChecker(fixtures = site))
                val unchanged = results.count { it.status == "unverändert" }
                val usable = results.count { it.status in setOf("neu", "geändert") }
                when {
                    usable == 0 && unchanged > 0 && results.none { it.status == "unklar" } -> Outcome.SkipRest("Alle Quellen unverändert")
                    usable == 0 -> Outcome.Stop("Keine Quelle lesbar: ${results.joinToString { "${it.id} ${it.status}" }}")
                    else -> Outcome.Done(results.joinToString { "${it.id} ${it.status}" })
                }
            }
            "sections" ->
                Outcome.Done(
                    SectionsRunner.run(root, runId, Fetcher(fixtures = site)).entries.joinToString { "${it.key}: ${it.value}" },
                )
            "extract" -> {
                copy("candidates.yaml")
                val tree = RunFiles.yaml.readTree(dir.resolve("candidates.yaml").toFile())
                val list = if (tree.isArray) tree else tree["candidates"]
                if (list == null || list.isEmpty) {
                    Outcome.SkipRest("Keine Kandidaten")
                } else {
                    copy("coverage.yaml")
                    val c = Coverage.run(root, runId)
                    if (c.violations.isEmpty()) {
                        Outcome.Done("${list.size()} Kandidaten, Abdeckung vollständig")
                    } else {
                        Outcome.Stop("Abdeckung: ${c.violations.joinToString("; ")}")
                    }
                }
            }
            "verify" -> {
                val located = Locate.run(root, runId)
                copy("verified.yaml")
                val tree = RunFiles.yaml.readTree(dir.resolve("verified.yaml").toFile())
                val items = if (tree.isArray) tree.toList() else tree["verified"]?.toList().orEmpty()
                val blocked =
                    items.filter { v ->
                        v["verdict"]?.asText() == "widersprüchlich" ||
                            v["questions"]?.any { it["blocking"]?.asText() in setOf("ja", "true") } == true
                    }
                if (blocked.isNotEmpty()) {
                    Outcome.Stop("Haltepunkt bei ${blocked.joinToString { it["candidate"].asText() }}")
                } else {
                    Outcome.Done(
                        "${located.count {
                            it.status == "gefunden"
                        }} gefunden, ${located.count { it.status != "gefunden" }} nicht auffindbar",
                    )
                }
            }
            "propose" -> {
                val ids = AssignIds.run(root, runId)
                copyTree(llm.resolve("data"), root.resolve("data"))
                copy("proposal.md")
                Outcome.Done("Entwurf aus Fixture übernommen, ${ids.ids.size} Fakt-IDs vergeben")
            }
            "validate" -> {
                val errors = Validator.validate(root, schemaDir, today).filter { it.severity == Severity.ERROR }
                if (errors.isNotEmpty()) throw IllegalArgumentException("Validator: ${errors.size} Fehler, erster: ${errors.first()}")
                Outcome.Done("Validator ohne Fehler (./gradlew check läuft im Trockenlauf nicht)")
            }
            "pr" -> {
                val r = Pr.run(root, runId, NoGhRunner, today)
                Outcome.Done(r.url ?: "${r.branch} (lokal): ${r.note}")
            }
            "review" -> Outcome.Done("${reviewList("review.yaml")["befunde"].size()} Befunde, alle Sichten beantwortet")
            "fix" -> fix()
            "nachpruefung" -> {
                val tree = fixtureTree("nachpruefung.yaml")
                val missing = tree["befunde"]?.filter { it["umgesetzt"]?.asText() != "ja" }?.map { it["id"].asText() }.orEmpty()
                val outside = tree["ausserhalb"]?.size() ?: 0
                if (missing.isEmpty() && outside == 0) {
                    Outcome.Done("alle Befunde umgesetzt")
                } else {
                    Outcome.Stop("Zurück zu fix: nicht umgesetzt ${missing.joinToString()}; Änderungen außerhalb: $outside")
                }
            }
            "abnahme" -> {
                val tree = fixtureTree("abnahme.yaml")
                if (tree["ergebnis"]?.asText() == "abgenommen") {
                    Outcome.Stop("abgenommen, Merge durch Justin")
                } else {
                    Outcome.Stop("abgelehnt, Zeilen ${tree["punkte"]?.joinToString { it["zeile"].asText() }.orEmpty()}")
                }
            }
            else -> throw IllegalArgumentException("Unbekannter Schritt: $step")
        }

    /** Befunde bleiben bis auf `status` und `nachweis` wie im Review; keiner darf offen bleiben. */
    private fun fix(): Outcome {
        val before = RunFiles.yaml.readTree(reviewFile().toFile())
        val after = reviewList("review-fix.yaml")
        val changed = Review.changes(before, after)
        val open = after["befunde"].count { it["status"].asText() == "offen" }
        return when {
            changed.isNotEmpty() -> Outcome.Stop("Befundliste über status und nachweis hinaus geändert: ${changed.joinToString()}")
            open > 0 -> Outcome.Stop("$open Befunde offen")
            else -> Outcome.Done("${after["befunde"].size()} Befunde behoben oder widerlegt")
        }
    }

    /** Kopiert die Befundliste aus der Fixture [name] nach `runs/<id>/review/<pr>.yaml` und prüft sie mit dem Validator. */
    private fun reviewList(name: String): JsonNode {
        val node = fixtureTree(name)
        val pr = node["pr"]?.asText().orEmpty()
        if (!PR_NUMBER.matches(pr)) throw IllegalArgumentException("Befundliste llm/$name: pr fehlt oder ist keine Zahl")
        Files.createDirectories(dir.resolve("review"))
        Files.move(dir.resolve(name), dir.resolve("review/$pr.yaml"), StandardCopyOption.REPLACE_EXISTING)
        val errors = Review.check(dir, schemaDir)
        if (errors.isNotEmpty()) throw IllegalArgumentException("Befundliste: ${errors.size} Fehler, erster: ${errors.first()}")
        return node
    }

    private fun reviewFile(): Path = Files.list(dir.resolve("review")).use { s -> s.toList().single() }

    /** Kopiert die Fixture [name] in den Lauf und liest sie. */
    private fun fixtureTree(name: String): JsonNode {
        copy(name)
        return RunFiles.yaml.readTree(dir.resolve(name).toFile())
    }

    private fun mode() = RunFiles.yaml.readTree(dir.resolve("triage.yaml").toFile())["mode"].asText()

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
        val PR_NUMBER = Regex("[0-9]{1,6}")
    }

    /** `git` läuft echt, `gh` ist gesperrt: Der Trockenlauf pusht nie und erstellt nie einen PR. */
    private object NoGhRunner : Runner {
        override fun run(
            dir: Path,
            cmd: List<String>,
        ): ProcResult = if (cmd[0] == "gh") throw IOException("Trockenlauf: gh gesperrt") else SystemRunner.run(dir, cmd)
    }
}
