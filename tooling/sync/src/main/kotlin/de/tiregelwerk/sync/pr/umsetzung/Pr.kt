package de.tiregelwerk.sync.pr.umsetzung

import de.tiregelwerk.sync.gemeinsam.pruefung.requireCheck
import de.tiregelwerk.sync.gemeinsam.umsetzung.ProcResult
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import de.tiregelwerk.sync.propose.pruefung.propose
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate

/** Ergebnis von `pr`: [url] ist `null`, wenn kein PR entstanden ist und der Branch lokal geblieben ist ([note] sagt warum). */
data class PrResult(
    val branch: String,
    val commit: String,
    val url: String?,
    val note: String?,
)

/**
 * `pr`: legt `sync/<modus>-<datum>-<kurzname>` an, committet die Änderungen in `data/`
 * und erstellt mit `gh` einen Pull Request gegen `main` (Label = Modus, Text = `proposal.md`, danach der erzeugte `pruefbericht.md`).
 * Ist der Text zu lang, wird der erzeugte Bericht nur im PR-Text gekürzt
 * (`Report.build(compact = true)`), die Datei bleibt vollständig. Nie `--force`, nie Push auf `main`.
 *
 * Vorher muss `check --step propose` grün sein. Ohne `gh`, ohne Anmeldung oder bei einem Fehler von Push und `gh` bleibt der
 * Branch lokal und [PrResult.note] sagt warum. Ein erneuter Aufruf setzt auf diesem Branch auf (kein zweiter Commit)
 * und gibt einen schon offenen PR zum Branch zurück.
 */
object Pr {
    internal const val MAX_BODY = 65000
    internal const val PROPOSAL_FILE = "proposal.md"
    internal const val BODY_FILE = "pr-body.md"

    /** Trenner zwischen `proposal.md` und Prüfbericht im PR-Text. */
    internal const val REPORT_SEP = "\n\n---\n\n"

    internal fun joinReport(
        proposal: String,
        report: String,
    ) = proposal + REPORT_SEP + report.trimEnd()

    /** Der Prüfbericht im PR-Text [body] (nach dem letzten Trenner mit Überschrift); `null`, wenn es keinen gibt. */
    internal fun reportOf(body: String): String? {
        val at = body.lastIndexOf(REPORT_SEP + Report.HEADING)
        return if (at < 0) null else body.substring(at + REPORT_SEP.length).trimEnd()
    }

    /** Zeile in der Commit-Nachricht, die den Branch an den Lauf bindet (für die Wiederaufnahme). */
    private const val RUN_LINE = "Lauf: "
    private val UMLAUTS = mapOf('ä' to "ae", 'ö' to "oe", 'ü' to "ue", 'ß' to "ss")

    fun slug(text: String): String =
        text
            .lowercase()
            .flatMap { c -> (UMLAUTS[c] ?: c.toString()).toList() }
            .joinToString("")
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(40)
            .trim('-')

    fun run(
        root: Path,
        runId: String,
        runner: Runner = SystemRunner,
        today: LocalDate = LocalDate.now(),
    ): PrResult {
        val dir = RunFiles.runDir(root, runId)
        val auftrag = RunFiles.yaml.readTree(dir.resolve(RunFiles.AUFTRAG).toFile())
        val mode = RunFiles.mode(auftrag)
        val area = auftrag["area"]?.asText().orEmpty()
        val short = slug(area).ifEmpty { slug(auftrag["keywords"]?.firstOrNull()?.asText().orEmpty()) }.ifEmpty { slug(runId) }
        val proposalFile = dir.resolve(PROPOSAL_FILE)
        require(Files.exists(proposalFile)) { "proposal.md fehlt in runs/$runId" }
        val proposal = Files.readString(proposalFile).trimEnd()
        requireFits(proposal)
        requireCheck(root, runId) { propose() }

        fun git(vararg args: String): ProcResult = runner.run(root, listOf("git") + args)

        fun gitOk(vararg args: String): String {
            val r = git(*args)
            if (r.exit != 0) throw IOException("git ${args.joinToString(" ")} fehlgeschlagen: ${r.err.trim()}")
            return r.out.trim()
        }
        gitOk("rev-parse", "--is-inside-work-tree")
        require(git("diff", "--cached", "--quiet").exit == 0) { "Im Index liegen schon Änderungen; erst committen oder zurücksetzen" }
        resumable(root, runner, mode, runId, dir, proposal)?.let { return publish(root, runner, it) }
        require(
            gitOk("status", "--porcelain", "--", "data").isNotEmpty(),
        ) { "Keine Änderungen in data/: Abbruch ohne Ergebnis (Abschnitt 4.3)" }
        val branch = "sync/$mode-$today-$short"
        require(git("rev-parse", "--verify", "--quiet", "refs/heads/$branch").exit != 0) { "Branch existiert schon: $branch" }

        // Vor dem Anlegen des Branches: der Bericht liest den Diff gegen HEAD.
        val body = prBody(root, runId, runner, proposal)

        val title = if (area.isNotBlank()) "$mode: ${area.take(80)}" else "$mode: $runId"
        gitOk("checkout", "-b", branch)
        gitOk("add", "--", "data")
        gitOk("commit", "-m", title, "-m", "$RUN_LINE$runId")
        val commit = gitOk("rev-parse", "HEAD")

        val bodyFile = dir.resolve(BODY_FILE).also { Files.writeString(it, body) }
        return publish(root, runner, Draft(branch, commit, title, mode, bodyFile))
    }

    /**
     * Ein früherer Aufruf hat Branch und Commit angelegt, aber keinen PR: wir stehen auf `sync/<modus>-*`, `data/` ist
     * sauber, der letzte Commit ändert `data/`, nennt diesen Lauf (`Lauf: <id>`) und `pr-body.md` liegt im Lauf. Der Name wird
     * nicht neu berechnet (das Datum kann abweichen). Hat sich `proposal.md` seit dem Commit geändert, bricht es ab: Der
     * Bericht lässt sich nach dem Commit nicht mehr neu bauen (er liest den Diff gegen HEAD).
     */
    private fun resumable(
        root: Path,
        runner: Runner,
        mode: String,
        runId: String,
        dir: Path,
        proposal: String,
    ): Draft? {
        val bodyFile = dir.resolve(BODY_FILE)
        if (!Files.exists(bodyFile)) return null

        fun out(vararg args: String): String? =
            runner
                .run(root, listOf("git") + args)
                .takeIf { it.exit == 0 }
                ?.out
                ?.trim()
        val branch = out("rev-parse", "--abbrev-ref", "HEAD")?.takeIf { it.startsWith("sync/$mode-") } ?: return null
        if (!out("status", "--porcelain", "--", "data").isNullOrEmpty()) return null
        if (out("show", "--name-only", "--format=", "HEAD", "--", "data").isNullOrEmpty()) return null
        if (out("log", "-1", "--format=%B")?.lines()?.contains("$RUN_LINE$runId") != true) return null
        val commit = out("rev-parse", "HEAD") ?: return null
        val title = out("log", "-1", "--format=%s") ?: return null
        require(Files.readString(bodyFile).startsWith(proposal)) {
            "proposal.md weicht von runs/$runId/pr-body.md ab (Branch $branch): Branch verwerfen und pr neu starten"
        }
        return Draft(branch, commit, title, mode, bodyFile)
    }

    /** `proposal.md` plus Prüfbericht (6.5); `verified.yaml` ist durch die Prüfung von `propose` da. */
    private fun prBody(
        root: Path,
        runId: String,
        runner: Runner,
        proposal: String,
    ): String {
        val report = requireNotNull(Report.build(root, runId, runner)) { "verified.yaml fehlt in runs/$runId" }
        Files.writeString(RunFiles.runDir(root, runId).resolve("pruefbericht.md"), report)

        fun join(text: String) = joinReport(proposal, text)
        val full = join(report)
        // Zu lang: nur der PR-Text wird kompakt, pruefbericht.md bleibt vollständig.
        val body = if (full.length > MAX_BODY) join(requireNotNull(Report.build(root, runId, runner, compact = true))) else full
        requireFits(body)
        return body
    }

    internal fun requireFits(text: String) =
        require(text.length <= MAX_BODY) { "PR-Text zu lang (${text.length} Zeichen, höchstens $MAX_BODY)" }

    /** Alles, was nach dem Commit für Push und Pull Request gebraucht wird. */
    private class Draft(
        val branch: String,
        val commit: String,
        val title: String,
        val mode: String,
        val bodyFile: Path,
    )

    /** Push, Label und `gh pr create`; ohne `gh`, ohne Anmeldung oder bei einem Fehler bleibt der Branch lokal. */
    private fun publish(
        root: Path,
        runner: Runner,
        draft: Draft,
    ): PrResult {
        val runId = draft.bodyFile.parent.fileName
        val retry = "Nach Behebung erneut: pr --run $runId."

        fun local(
            reason: String,
            pushed: Boolean = false,
        ) = PrResult(
            draft.branch,
            draft.commit,
            null,
            if (pushed) {
                "$reason Branch ${draft.branch} ist gepusht, der PR fehlt. PR von Hand erstellen (Text: runs/$runId/pr-body.md) oder $retry"
            } else {
                "$reason Branch ${draft.branch} bleibt lokal. Pushen und PR von Hand erstellen (Text: runs/$runId/pr-body.md) oder $retry"
            },
        )
        val auth = runCatching { runner.run(root, listOf("gh", "auth", "status", "--hostname", "github.com")) }.getOrNull()
        if (auth == null) return local("gh nicht verfügbar.")
        if (auth.exit != 0) return local("gh nicht angemeldet (gh auth login).")
        val push = runner.run(root, listOf("git", "push", "-u", "origin", draft.branch))
        if (push.exit != 0) return local("git push -u origin ${draft.branch} fehlgeschlagen: ${push.err.trim()}.")
        return try {
            PrResult(draft.branch, draft.commit, openPr(root, runner, draft) ?: createPr(root, runner, draft), null)
        } catch (e: IOException) {
            local("${e.message}.", pushed = true)
        }
    }

    /** URL eines schon offenen PR zum Branch, sonst `null`. */
    private fun openPr(
        root: Path,
        runner: Runner,
        draft: Draft,
    ): String? {
        val list = runner.run(root, listOf("gh", "pr", "list", "--head", draft.branch, "--state", "open", "--json", "url"))
        if (list.exit != 0) throw IOException("gh pr list fehlgeschlagen: ${list.err.trim()}")
        return RunFiles.json
            .readTree(list.out)
            .firstOrNull()
            ?.get("url")
            ?.asText()
    }

    private fun createPr(
        root: Path,
        runner: Runner,
        draft: Draft,
    ): String {
        ensureLabel(root, runner, draft.mode)
        val created =
            runner.run(
                root,
                listOf("gh", "pr", "create", "--base", "main", "--head", draft.branch) +
                    listOf("--title", draft.title, "--body-file", draft.bodyFile.toString(), "--label", draft.mode),
            )
        if (created.exit != 0) throw IOException("gh pr create fehlgeschlagen: ${created.err.trim()}")
        return created.out
            .lines()
            .lastOrNull { it.isNotBlank() }
            ?.trim() ?: throw IOException("gh pr create hat keine URL ausgegeben")
    }

    private fun ensureLabel(
        root: Path,
        runner: Runner,
        label: String,
    ) {
        val list = runner.run(root, listOf("gh", "label", "list", "--json", "name", "--limit", "200"))
        if (list.exit != 0) throw IOException("gh label list fehlgeschlagen: ${list.err.trim()}")
        if (RunFiles.json.readTree(list.out).any { it["name"]?.asText() == label }) return
        val created = runner.run(root, listOf("gh", "label", "create", label))
        if (created.exit != 0) throw IOException("gh label create fehlgeschlagen: ${created.err.trim()}")
    }
}
