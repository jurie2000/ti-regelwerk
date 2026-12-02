package de.tiregelwerk.sync

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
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
    override fun run(
        dir: Path,
        cmd: List<String>,
    ): ProcResult {
        val out = Files.createTempFile("sync-out", ".txt")
        val err = Files.createTempFile("sync-err", ".txt")
        try {
            val p =
                ProcessBuilder(cmd)
                    .directory(dir.toFile())
                    .redirectOutput(out.toFile())
                    .redirectError(err.toFile())
                    .start()
                    .also { it.outputStream.close() }
            if (!p.waitFor(120, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                throw IOException("Zeitüberschreitung: ${cmd.joinToString(" ")}")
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
 * falls vorhanden). Nie `--force`, nie Push auf `main`. Ohne `gh` bleibt der Branch lokal.
 */
object Pr {
    private val MODES = setOf("neu", "spec", "korrektur")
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
        val mode = triage["mode"]?.asText()
        require(mode in MODES) { "triage.yaml: mode muss neu, spec oder korrektur sein (ist: $mode)" }
        val area = triage["area"]?.asText().orEmpty()
        val short = slug(area).ifEmpty { slug(triage["keywords"]?.firstOrNull()?.asText().orEmpty()) }.ifEmpty { slug(runId) }
        val proposalFile = dir.resolve("proposal.md")
        require(Files.exists(proposalFile)) { "proposal.md fehlt in runs/$runId" }
        val reportFile = dir.resolve("pruefbericht.md")
        val proposal = Files.readString(proposalFile).trimEnd()
        require(proposal.length <= MAX_BODY) { "PR-Text zu lang (${proposal.length} Zeichen, höchstens $MAX_BODY)" }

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

        // Prüfbericht (6.5) aus verified.yaml und Diff, solange noch kein Branch angelegt ist; sonst ein handgeschriebener.
        val built = Report.build(root, runId, runner)?.also { Files.writeString(reportFile, it) }
        val report = built ?: reportFile.takeIf { Files.exists(it) }?.let { Files.readString(it) }

        fun join(text: String?) = if (text != null) proposal + "\n\n---\n\n" + text.trimEnd() else proposal
        var body = join(report)
        // Zu lang: nur der PR-Text wird kompakt, pruefbericht.md bleibt vollständig.
        if (body.length > MAX_BODY && built != null) body = join(Report.build(root, runId, runner, compact = true))
        require(body.length <= MAX_BODY) { "PR-Text zu lang (${body.length} Zeichen, höchstens $MAX_BODY)" }

        val title = if (area.isNotBlank()) "$mode: ${area.take(80)}" else "$mode: $runId"
        gitOk("checkout", "-b", branch)
        gitOk("add", "--", "data")
        gitOk("commit", "-m", title)
        val commit = gitOk("rev-parse", "HEAD")

        val bodyFile = dir.resolve("pr-body.md").also { Files.writeString(it, body) }
        val gh = runCatching { runner.run(root, listOf("gh", "--version")) }.getOrNull()
        if (gh == null || gh.exit != 0) {
            return PrResult(
                branch,
                commit,
                null,
                "gh nicht verfügbar: Branch $branch bleibt lokal. Pushen und PR von Hand erstellen (Text: runs/$runId/pr-body.md).",
            )
        }
        gitOk("push", "-u", "origin", branch)
        ensureLabel(root, runner, mode!!)
        val created =
            runner.run(
                root,
                listOf(
                    "gh",
                    "pr",
                    "create",
                    "--base",
                    "main",
                    "--head",
                    branch,
                    "--title",
                    title,
                    "--body-file",
                    bodyFile.toString(),
                    "--label",
                    mode,
                ),
            )
        if (created.exit != 0) throw IOException("gh pr create fehlgeschlagen: ${created.err.trim()}")
        return PrResult(
            branch,
            commit,
            created.out
                .lines()
                .lastOrNull { it.isNotBlank() }
                ?.trim(),
            null,
        )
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
