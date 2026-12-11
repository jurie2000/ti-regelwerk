package de.tiregelwerk.sync.vorbereitung.pruefung

import de.tiregelwerk.sync.abnahme.umsetzung.AbnahmeInput
import de.tiregelwerk.sync.gemeinsam.umsetzung.ProcResult
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/** Ist der Hook `agent-guard.py` eingebunden, und erlaubt und sperrt er richtig? */
internal class HookCheck(
    private val timeout: Duration,
) {
    /** Ein Aufruf des Hooks mit erwartetem Ergebnis; [path] relativ zum Worktree. */
    private class Probe(
        val profile: String,
        val tool: String,
        val path: String,
        val allowed: Boolean,
    )

    fun problems(c: Checkouts): List<String> {
        val hook = c.main.resolve(HOOK)
        if (!hook.isRegularFile()) return listOf("Hook fehlt: $hook. Abhilfe: git -C ${c.main} pull --ff-only")
        val inactive =
            PROBES.map { it.profile }.distinct().mapNotNull { profile ->
                val agent = c.main.resolve(".claude/agents/$profile.md")
                if (agent.isRegularFile() && "agent-guard.py\" $profile'" in agent.readText()) {
                    null
                } else {
                    "Hook nicht aktiv: $agent ruft agent-guard.py nicht mit Profil $profile auf. " +
                        "Abhilfe: Frontmatter mit origin/main vergleichen"
                }
            }
        return inactive + PROBES.mapNotNull { probeProblem(hook, c.main, c.worktree, it) }
    }

    private fun probeProblem(
        hook: Path,
        project: Path,
        worktree: Path,
        probe: Probe,
    ): String? {
        val label = "Hook-Profil ${probe.profile}: ${probe.tool} ${probe.path}"
        val result =
            try {
                call(hook, project, worktree, probe)
            } catch (e: IOException) {
                return "$label: ${e.message}. Abhilfe: python3 installiert? Hook $hook von Hand aufrufen"
            }
        val expected = if (probe.allowed) 0 else 2
        if (result.exit == expected) return null
        val stderr =
            result.err
                .trim()
                .take(MAX_STDERR)
                .let { if (it.isEmpty()) "" else " ($it)" }
        return "$label ergibt Exit ${result.exit} statt $expected$stderr. Abhilfe: $hook mit origin/main vergleichen"
    }

    private fun call(
        hook: Path,
        project: Path,
        worktree: Path,
        probe: Probe,
    ): ProcResult {
        val file = worktree.resolve(probe.path)
        val input = mapOf("tool_name" to probe.tool, "tool_input" to mapOf("file_path" to "$file"), "cwd" to "$project")
        val err = Files.createTempFile("preflight-hook", ".txt")
        try {
            val process =
                ProcessBuilder("python3", "$hook", probe.profile)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(err.toFile())
                    .also { it.environment()["CLAUDE_PROJECT_DIR"] = "$project" }
                    .start()
            try {
                process.outputStream.use { it.write(RunFiles.json.writeValueAsBytes(input)) }
            } catch (_: IOException) {
                // Broken pipe: Der Hook endete, ohne stdin zu lesen; Exit-Code und stderr sagen, warum.
            }
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                throw IOException("Zeitüberschreitung nach ${timeout.toMillis()} ms: Hook $hook in $project")
            }
            return ProcResult(process.exitValue(), "", Files.readString(err))
        } finally {
            Files.deleteIfExists(err)
        }
    }

    private companion object {
        const val HOOK = ".claude/hooks/agent-guard.py"
        const val MAX_STDERR = 300
        val PROBES =
            listOf(
                Probe("extractor", "Write", "runs/preflight/candidates.yaml", true),
                Probe("extractor", "Write", "data/preflight.yaml", false),
                Probe("gegenpruefer", "Read", "runs/preflight/verify-input.yaml", true),
                Probe("gegenpruefer", "Write", "runs/preflight/verified.yaml", true),
                Probe("gegenpruefer", "Read", "data/preflight.yaml", false),
                Probe("bearbeiter", "Write", "data/preflight.yaml", true),
                Probe("bearbeiter", "Write", "rules/preflight.md", false),
            ) +
                listOf("pruefer", "abnahme").flatMap {
                    listOf(Probe(it, "Read", "data/preflight.yaml", true), Probe(it, "Write", "data/preflight.yaml", false))
                } +
                // Eingabe der `abnahme` aus `agent-input`: lesbar, aber nicht beschreibbar.
                listOf(
                    Probe("abnahme", "Read", "runs/preflight/abnahme/${AbnahmeInput.FULL_DIFF}", true),
                    Probe("abnahme", "Write", "runs/preflight/abnahme/${AbnahmeInput.FULL_DIFF}", false),
                    Probe("abnahme", "Write", "runs/preflight/abnahme/../../../data/preflight.yaml", false),
                    Probe("abnahme", "Read", "runs/preflight/abnahme/../../../.git/HEAD", false),
                    Probe("gegenpruefer", "Read", "runs/preflight/abnahme/${AbnahmeInput.FULL_DIFF}", false),
                )
    }
}
