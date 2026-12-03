package de.tiregelwerk.sync

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Ergebnis eines externen Aufrufs. */
data class ProcResult(
    val exit: Int,
    val out: String,
    val err: String,
)

/** Startet externe Programme (git, gh) ohne Shell. Lässt sich im Test ersetzen. */
fun interface Runner {
    /** Wirft `IOException`, wenn das Programm nicht gestartet werden kann. */
    fun run(
        dir: Path,
        cmd: List<String>,
    ): ProcResult
}

object SystemRunner : Runner {
    private val TIMEOUT = Duration.ofSeconds(120)

    override fun run(
        dir: Path,
        cmd: List<String>,
    ) = run(dir, cmd, TIMEOUT)

    internal fun run(
        dir: Path,
        cmd: List<String>,
        timeout: Duration,
    ): ProcResult {
        val out = Files.createTempFile("sync-out", ".txt")
        val err = Files.createTempFile("sync-err", ".txt")
        try {
            val p =
                ProcessBuilder(cmd)
                    .directory(dir.toFile())
                    .redirectOutput(out.toFile())
                    .redirectError(err.toFile())
                    // Ohne Terminal darf git nicht auf Passwort oder Passphrase warten.
                    .also {
                        it.environment().putIfAbsent("GIT_TERMINAL_PROMPT", "0")
                        it.environment().putIfAbsent("GIT_SSH_COMMAND", "ssh -o BatchMode=yes")
                    }.start()
                    .also { it.outputStream.close() }
            if (!p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                p.descendants().forEach { it.destroyForcibly() }
                p.destroyForcibly()
                throw IOException("Zeitüberschreitung nach ${timeout.toMillis()} ms in $dir: ${cmd.joinToString(" ")}")
            }
            return ProcResult(p.exitValue(), Files.readString(out), Files.readString(err))
        } finally {
            Files.deleteIfExists(out)
            Files.deleteIfExists(err)
        }
    }
}

/** Ergebnis von `pr`: [url] ist `null`, wenn `gh` fehlt und der Branch lokal geblieben ist ([note] sagt warum). */
data class PrResult(
    val branch: String,
    val commit: String,
    val url: String?,
    val note: String?,
)

/**
 * `pr`: legt `sync/<modus>-<datum>-<kurzname>` an, committet die Änderungen in `data/`
 * und erstellt mit `gh` einen Pull Request gegen `main` (Label = Modus, Text = `proposal.md`, danach `pruefbericht.md`,
 * falls vorhanden). Ist der Text zu lang, wird der erzeugte Bericht nur im PR-Text gekürzt
 * (`Report.build(compact = true)`), die Datei bleibt vollständig. Nie `--force`, nie Push auf `main`. Ohne `gh` bleibt der Branch lokal.
 */
object Pr {
    private const val MAX_BODY = 65000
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
        val triage = RunFiles.yaml.readTree(dir.resolve("triage.yaml").toFile())
        val mode = RunFiles.mode(triage)
        val area = triage["area"]?.asText().orEmpty()
        val short = slug(area).ifEmpty { slug(triage["keywords"]?.firstOrNull()?.asText().orEmpty()) }.ifEmpty { slug(runId) }
        val proposalFile = dir.resolve("proposal.md")
        require(Files.exists(proposalFile)) { "proposal.md fehlt in runs/$runId" }
        val proposal = Files.readString(proposalFile).trimEnd()
        requireFits(proposal)

        fun git(vararg args: String): ProcResult = runner.run(root, listOf("git") + args)

        fun gitOk(vararg args: String): String {
            val r = git(*args)
            if (r.exit != 0) throw IOException("git ${args.joinToString(" ")} fehlgeschlagen: ${r.err.trim()}")
            return r.out.trim()
        }
        gitOk("rev-parse", "--is-inside-work-tree")
        require(git("diff", "--cached", "--quiet").exit == 0) { "Im Index liegen schon Änderungen; erst committen oder zurücksetzen" }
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
        gitOk("commit", "-m", title)
        val commit = gitOk("rev-parse", "HEAD")

        val bodyFile = dir.resolve("pr-body.md").also { Files.writeString(it, body) }
        return publish(root, runner, Draft(branch, commit, title, mode, bodyFile))
    }

    /** `proposal.md` plus Prüfbericht (6.5); ohne `verified.yaml` ein handgeschriebener Bericht, falls vorhanden. */
    private fun prBody(
        root: Path,
        runId: String,
        runner: Runner,
        proposal: String,
    ): String {
        val reportFile = RunFiles.runDir(root, runId).resolve("pruefbericht.md")
        val built = Report.build(root, runId, runner)?.also { Files.writeString(reportFile, it) }
        val report = built ?: reportFile.takeIf { Files.exists(it) }?.let { Files.readString(it) }

        fun join(text: String?) = if (text != null) proposal + "\n\n---\n\n" + text.trimEnd() else proposal
        val full = join(report)
        // Zu lang: nur der PR-Text wird kompakt, pruefbericht.md bleibt vollständig.
        val body =
            if (full.length > MAX_BODY && built != null) join(Report.build(root, runId, runner, compact = true)) else full
        requireFits(body)
        return body
    }

    private fun requireFits(text: String) =
        require(text.length <= MAX_BODY) { "PR-Text zu lang (${text.length} Zeichen, höchstens $MAX_BODY)" }

    /** Alles, was nach dem Commit für Push und Pull Request gebraucht wird. */
    private class Draft(
        val branch: String,
        val commit: String,
        val title: String,
        val mode: String,
        val bodyFile: Path,
    )

    /** Push, Label und `gh pr create`; ohne `gh` bleibt der Branch lokal. */
    private fun publish(
        root: Path,
        runner: Runner,
        draft: Draft,
    ): PrResult {
        val gh = runCatching { runner.run(root, listOf("gh", "--version")) }.getOrNull()
        if (gh == null || gh.exit != 0) {
            val runId = draft.bodyFile.parent.fileName
            return PrResult(
                draft.branch,
                draft.commit,
                null,
                "gh nicht verfügbar: Branch ${draft.branch} bleibt lokal. Pushen und PR von Hand erstellen (Text: runs/$runId/pr-body.md).",
            )
        }
        val push = runner.run(root, listOf("git", "push", "-u", "origin", draft.branch))
        if (push.exit != 0) throw IOException("git push -u origin ${draft.branch} fehlgeschlagen: ${push.err.trim()}")
        ensureLabel(root, runner, draft.mode)
        val created =
            runner.run(
                root,
                listOf("gh", "pr", "create", "--base", "main", "--head", draft.branch) +
                    listOf("--title", draft.title, "--body-file", draft.bodyFile.toString(), "--label", draft.mode),
            )
        if (created.exit != 0) throw IOException("gh pr create fehlgeschlagen: ${created.err.trim()}")
        val url =
            created.out
                .lines()
                .lastOrNull { it.isNotBlank() }
                ?.trim()
        return PrResult(draft.branch, draft.commit, url, null)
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
