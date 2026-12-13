package de.tiregelwerk.sync

import de.tiregelwerk.sync.ablauf.pruefung.CheckStep
import de.tiregelwerk.sync.ablauf.pruefung.RunCheck
import de.tiregelwerk.sync.ablauf.umsetzung.Agent
import de.tiregelwerk.sync.ablauf.umsetzung.AgentInput
import de.tiregelwerk.sync.ablauf.umsetzung.CheckUpdates
import de.tiregelwerk.sync.ablauf.umsetzung.PackageLoop
import de.tiregelwerk.sync.ablauf.umsetzung.Pipeline
import de.tiregelwerk.sync.ablauf.umsetzung.Split
import de.tiregelwerk.sync.abnahme.umsetzung.GatesFile
import de.tiregelwerk.sync.abnahme.umsetzung.PrText
import de.tiregelwerk.sync.discover.umsetzung.Discover
import de.tiregelwerk.sync.discover.umsetzung.Discoverer
import de.tiregelwerk.sync.extract.pruefung.Coverage
import de.tiregelwerk.sync.fetch.umsetzung.Fetch
import de.tiregelwerk.sync.gemeinsam.umsetzung.Fetcher
import de.tiregelwerk.sync.gemeinsam.umsetzung.Refs
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunStateStore
import de.tiregelwerk.sync.klaeren.umsetzung.Find
import de.tiregelwerk.sync.pr.umsetzung.Pr
import de.tiregelwerk.sync.propose.umsetzung.AssignIds
import de.tiregelwerk.sync.propose.umsetzung.DraftFacts
import de.tiregelwerk.sync.review.umsetzung.ReviewInit
import de.tiregelwerk.sync.review.umsetzung.ReviewList
import de.tiregelwerk.sync.scope.umsetzung.Scope
import de.tiregelwerk.sync.scope.umsetzung.summary
import de.tiregelwerk.sync.sections.umsetzung.SectionsRunner
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourcesChecker
import de.tiregelwerk.sync.verify.umsetzung.Locate
import de.tiregelwerk.sync.vorbereitung.pruefung.Preflight
import de.tiregelwerk.sync.vorbereitung.umsetzung.Prepare
import java.io.FileNotFoundException
import java.io.IOException
import java.io.PrintStream
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlin.system.exitProcess

/** So viele nicht aufgelöste Versionen zeigt `discover` einzeln, der Rest wird gezählt. */
private const val UNRESOLVED_SHOWN = 5

private const val USAGE =
    """Aufruf:
  run-state --run <id> --step <id> --status <wert> [--note <text>] [--pr <url>] [--auftrag <text>] [--rest skipped] [--root <pfad>]
  discover --run <id> [--root <pfad>]
  fetch --run <id> [--root <pfad>]
  scope --run <id> [--root <pfad>]
  pr --run <id> [--root <pfad>]
  dry-run --run <id> --fixtures <verzeichnis> --root <repo> [--stop-after <schritt>] [--auftrag <text>]
  sections --run <id> [--root <pfad>]
  locate --run <id> [--root <pfad>]
  coverage --run <id> [--root <pfad>]
  assign-ids --run <id> [--root <pfad>]
  draft-facts --run <id> [--date <JJJJ-MM-TT>] [--root <pfad>]
  check --run <id> --step <discover|extract|verify|propose|review> [--root <pfad>]
  split --run <id> --to <neue-id> --sources <quelle,quelle> [--root <pfad>]
  find --text <satz> [--root <haupt-checkout>]
  prepare [--auftrag-datei <pfad>] [--root <haupt-checkout>] [--session <pfad>]
  preflight [--root <worktree>] [--session <pfad>]
  review-list --run <id> [--root <worktree>]
  review-init --pr <nr> [--root <worktree>]
  agent-input --run <id> --agent <name> [--paket <n>] [--base <ref>] [--root <worktree>]
  gates --run <id> [--base <ref>] [--root <worktree>]
  pr-text --run <id> [--root <worktree>]
  package-status --run <id> [--root <worktree>]
  package-close --run <id> --paket <n> [--root <worktree>]
  package-collect --run <id> [--root <worktree>]
  package-reset --run <id> [--root <worktree>]
  check-updates [--known <issues.json>] [--root <pfad>] [--fixtures <verzeichnis>]"""

internal class Command(
    val required: List<String>,
    val optional: List<String>,
    val exec: (Map<String, String>, PrintStream) -> Unit,
)

internal val COMMANDS =
    mapOf(
        "run-state" to
            Command(listOf("run", "step", "status"), listOf("note", "pr", "auftrag", "rest", "root")) { o, out ->
                require(o["rest"] == null || o["rest"] == "skipped") { "--rest kennt nur den Wert skipped" }
                val state =
                    RunStateStore(root(o)).update(
                        runId = o.getValue("run"),
                        step = o.getValue("step"),
                        status = o.getValue("status"),
                        note = o["note"],
                        pr = o["pr"],
                        auftrag = o["auftrag"] ?: "",
                        skipRest = o["rest"] != null,
                    )
                out.println("${state.runId}: ${state.status}")
            },
        "fetch" to
            Command(listOf("run"), listOf("root", "fixtures")) { o, out ->
                val r = Fetch.run(root(o), o.getValue("run"), SourcesChecker(fixtures = fixtures(o)))
                out.println(r.scope.summary())
                r.sources?.forEach { out.println("${it.id}: ${it.status}") }
            },
        "discover" to
            Command(listOf("run"), listOf("root", "fixtures")) { o, out ->
                val discoverer = Discoverer(Fetcher(fixtures = fixtures(o)))
                val catalog = Discover.run(root(o), o.getValue("run"), discoverer)
                if (catalog == null) out.println("übersprungen: der Katalog wird nur im Modus neu gebraucht")
                catalog?.forEach { out.println("${it.docType}: ${it.title} ${it.version ?: "-"}") }
                discoverer.skippedLinks.forEach { out.println("Warnung: ungültiger Link übersprungen: $it") }
                discoverer.broadHints.forEach { out.println("Warnung: Stichwort grenzt nicht ein: $it") }
                val unresolved = discoverer.unresolvedVersions
                unresolved.take(UNRESOLVED_SHOWN).forEach { out.println("Warnung: Version nicht aufgelöst: $it") }
                if (unresolved.size > UNRESOLVED_SHOWN) {
                    out.println("Warnung: Version nicht aufgelöst: ${unresolved.size - UNRESOLVED_SHOWN} weitere")
                }
            },
        "scope" to
            Command(listOf("run"), listOf("root")) { o, out ->
                val r = Scope.run(root(o), o.getValue("run"))
                out.println(r.summary())
            },
        "pr" to
            Command(listOf("run"), listOf("root")) { o, out ->
                val r = Pr.run(root(o), o.getValue("run"))
                out.println("Branch ${r.branch} (${r.commit.take(7)})")
                out.println(r.url ?: r.note)
            },
        "dry-run" to
            Command(listOf("run", "fixtures", "root"), listOf("stop-after", "auftrag")) { o, out ->
                val r = Pipeline(root(o), o.getValue("run"), Path.of(o.getValue("fixtures"))).run(o["stop-after"], o["auftrag"] ?: "")
                r.steps.forEach { out.println("${it.id}: ${it.status}${it.note?.let { n -> " ($n)" }.orEmpty()}") }
                out.println("Gesamtstatus: ${r.status}")
            },
        "sections" to
            Command(listOf("run"), listOf("root", "fixtures")) { o, out ->
                SectionsRunner.run(root(o), o.getValue("run"), Fetcher(fixtures = fixtures(o))).forEach { (id, n) ->
                    out.println("$id: $n Abschnitte")
                }
            },
        "locate" to
            Command(listOf("run"), listOf("root")) { o, out ->
                Locate.run(root(o), o.getValue("run")).forEach { out.println("${it.candidate}: ${it.status}") }
            },
        "coverage" to
            Command(listOf("run"), listOf("root")) { o, out ->
                val r = Coverage.run(root(o), o.getValue("run"))
                r.sources.forEach { out.println(it.line()) }
                require(r.violations.isEmpty()) { r.violations.joinToString("\n") }
            },
        "check-updates" to
            Command(emptyList(), listOf("root", "fixtures", "known")) { o, out ->
                val checkUpdates = CheckUpdates(Fetcher(fixtures = fixtures(o)), SourcesChecker(fixtures = fixtures(o)))
                out.println(checkUpdates.run(root(o), o["known"]?.let { Path.of(it) }).headline())
            },
        "assign-ids" to
            Command(listOf("run"), listOf("root")) { o, out ->
                AssignIds.run(root(o), o.getValue("run")).ids.forEach { out.println("${it.candidate}: ${it.id} (${it.change})") }
            },
        "draft-facts" to
            Command(listOf("run"), listOf("root", "date")) { o, out ->
                val date =
                    o["date"]?.let { d ->
                        runCatching {
                            java.time.LocalDate.parse(
                                d,
                            )
                        }.getOrElse { throw IllegalArgumentException("--date: JJJJ-MM-TT erwartet") }
                    } ?: java.time.LocalDate.now()
                val r = DraftFacts.run(root(o), o.getValue("run"), date)
                r.written.forEach { out.println("$it: geschrieben") }
                r.skipped.forEach { out.println("${it.candidate} (${it.id}): ${it.reason}") }
            },
        "check" to
            Command(listOf("run", "step"), listOf("root")) { o, out ->
                RunCheck.requireValid(root(o), o.getValue("run"), CheckStep.of(o.getValue("step")))
                out.println("${o.getValue("step")}: ok")
            },
        "split" to
            Command(listOf("run", "to", "sources"), listOf("root")) { o, out ->
                val sources = o.getValue("sources").split(',').toSet()
                val n = Split.run(root(o), o.getValue("run"), o.getValue("to"), sources)
                out.println("${o.getValue("to")}: $n Kandidaten aus ${sources.joinToString()}")
            },
        "find" to
            Command(listOf("text"), listOf("root")) { o, out ->
                out.print(RunFiles.yaml.writeValueAsString(Find().run(root(o), o.getValue("text"))))
            },
        "prepare" to
            Command(emptyList(), listOf("auftrag-datei", "root", "session")) { o, out ->
                val r = Prepare().run(root(o), o["auftrag-datei"]?.let { Path.of(it) }, session(o))
                out.println(r.lines())
            },
        "preflight" to
            Command(emptyList(), listOf("root", "session")) { o, out ->
                out.println("preflight ok: ${Preflight().run(root(o), session(o))}")
            },
        "package-status" to
            Command(listOf("run"), listOf("root")) { o, out ->
                out.println(PackageLoop.status(RunFiles.runDir(root(o), o.getValue("run"))))
            },
        "package-close" to
            Command(listOf("run", "paket"), listOf("root")) { o, out ->
                val paket = requireNotNull(o.getValue("paket").toIntOrNull()) { "--paket muss eine Zahl sein" }
                out.println("Paket $paket abgeschlossen: ${PackageLoop.close(root(o), o.getValue("run"), paket)} Kandidaten")
            },
        "package-collect" to
            Command(listOf("run"), listOf("root")) { o, out ->
                val r = PackageLoop.collect(root(o), o.getValue("run"))
                out.println("${r.packages} Pakete zusammengeführt: ${r.candidates} Kandidaten")
            },
        "package-reset" to
            Command(listOf("run"), listOf("root")) { o, out ->
                out.println("verworfen: ${PackageLoop.reset(root(o), o.getValue("run")).joinToString().ifEmpty { "nichts" }}")
            },
        "review-list" to
            Command(listOf("run"), listOf("root")) { o, out ->
                val r = ReviewList.list(root(o), o.getValue("run"))
                out.println("${r.findings} Befunde: ${r.list}, Kopie ${r.copy}")
            },
        "review-init" to
            Command(listOf("pr"), listOf("root")) { o, out ->
                val pr = requireNotNull(o.getValue("pr").toIntOrNull()?.takeIf { it > 0 }) { "--pr muss eine positive Zahl sein" }
                val r = ReviewInit.init(root(o), pr)
                out.println("Kopie ${r.copy}, Commit ${r.commit}")
            },
        "gates" to
            Command(listOf("run"), listOf("base", "root")) { o, out ->
                val runId = o.getValue("run")
                out.println(gatesOutcome(runId, GatesFile.run(root(o).toAbsolutePath().normalize(), runId, o["base"] ?: Refs.DEFAULT_BASE)))
            },
        "pr-text" to
            Command(listOf("run"), listOf("root")) { o, out ->
                out.println("PR-Text: ${PrText.run(root(o).toAbsolutePath().normalize(), o.getValue("run"))}")
            },
        "agent-input" to
            Command(listOf("run", "agent"), listOf("paket", "base", "root")) { o, out ->
                val paket = o["paket"]?.let { requireNotNull(it.toIntOrNull()) { "--paket muss eine Zahl sein" } }
                out.println(AgentInput.run(root(o), o.getValue("run"), Agent.of(o.getValue("agent")), paket, base = o["base"]))
            },
    )

/** Meldung zu den Ergebnissen von `gates`: bei roten Gates ein Fehler (Exit 1), sonst die Erfolgsmeldung. */
internal fun gatesOutcome(
    runId: String,
    red: List<String>,
): String {
    require(red.isEmpty()) { "gates: rot: ${red.joinToString("; ")} (Ergebnis in runs/$runId/abnahme/gates.txt)" }
    return "Gates grün: runs/$runId/abnahme/gates.txt"
}

private fun root(o: Map<String, String>) = Path.of(o["root"] ?: ".")

private fun session(o: Map<String, String>) = (o["session"] ?: System.getenv("CLAUDE_PROJECT_DIR"))?.let { Path.of(it) }

private fun fixtures(o: Map<String, String>) = o["fixtures"]?.let { Path.of(it) }

fun main(args: Array<String>) {
    exitProcess(run(args.toList(), System.out, System.err))
}

/** Exit-Codes: 0 ok, 1 ungültige Eingabe, 2 falscher Aufruf, 3 Lese-/Schreibfehler. */
internal fun run(
    args: List<String>,
    out: PrintStream,
    err: PrintStream,
): Int {
    val command = COMMANDS[args.firstOrNull()] ?: return usage(err, "Unbekannter Befehl")
    val opts = parseOptions(args.drop(1), command.required + command.optional).getOrElse { return usage(err, it.message) }
    command.required.firstOrNull { it !in opts }?.let { return usage(err, "--$it fehlt") }
    return try {
        command.exec(opts, out)
        0
    } catch (e: IllegalArgumentException) {
        err.println(e.message)
        1
    } catch (e: NoSuchFileException) {
        missing(err, e.file)
    } catch (e: FileNotFoundException) {
        missing(err, e.message)
    } catch (e: IOException) {
        err.println("Lesen/Schreiben fehlgeschlagen (Datei defekt?): ${e.message}")
        3
    }
}

private fun missing(
    err: PrintStream,
    file: String?,
): Int {
    err.println("Datei fehlt: $file")
    return 3
}

private fun usage(
    err: PrintStream,
    reason: String?,
): Int {
    err.println("$reason\n$USAGE")
    return 2
}

/** Paare `--name wert`; unbekannte oder doppelte Namen und Werte, die mit `--` beginnen, sind Fehler. */
internal fun parseOptions(
    args: List<String>,
    known: List<String>,
): Result<Map<String, String>> =
    runCatching {
        // Ein Wort ohne `--` an Namensposition: meist ein Wert mit Leerzeichen, den Gradle (`--args`) oder die Shell zerlegt hat.
        args.indices.firstOrNull { it % 2 == 0 && !args[it].startsWith("--") }?.let { i ->
            val before = args.subList(maxOf(0, i - 2), i).joinToString(" ")
            throw IllegalArgumentException(
                "Unerwartetes Argument '${args[i]}'" + (if (before.isEmpty()) "" else " nach '$before'") +
                    ": Werte mit Leerzeichen in einfache Anführungszeichen setzen, " +
                    "bei gradle: --args=\"run-state … --note 'Text mit Leerzeichen'\"",
            )
        }
        require(args.size % 2 == 0) { "Option ohne Wert: ${args.last()}" }
        val result = mutableMapOf<String, String>()
        args.chunked(2).forEach { (name, value) ->
            require(name.startsWith("--") && name.removePrefix("--") in known) { "Unbekannte Option: $name" }
            require(!value.startsWith("--")) { "Wert fehlt für $name" }
            require(result.put(name.removePrefix("--"), value) == null) { "Option doppelt: $name" }
        }
        result
    }
