package de.tiregelwerk.sync

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * `preflight`: Vorbedingungen eines Pflege-Laufs, bevor ein Agent startet. Prüft Worktree-Pfad, Stand gegenüber
 * `origin/main`, Ordner, Gleichstand mit dem Haupt-Checkout (von dort kommen Agents, Skills und Hook) und ob der Hook
 * mit den erwarteten Profilen antwortet. Ändert nichts außer `git fetch`; Abweichungen stehen gesammelt in der Meldung.
 */
object Preflight {
    private val FOLDERS = listOf("data", "schema", "rules", "playbooks", "tooling", ".claude")
    private val IGNORED = listOf("runs/x", "review/x", ".herdr/x")
    private const val HOOK = ".claude/hooks/agent-guard.py"

    /** Ein Aufruf des Hooks mit erwartetem Ergebnis; [path] relativ zum Worktree. */
    private class Probe(
        val profile: String,
        val tool: String,
        val path: String,
        val allowed: Boolean,
    )

    private val PROBES =
        listOf(
            Probe("extractor", "Write", "runs/preflight/candidates.yaml", true),
            Probe("extractor", "Write", "data/preflight.yaml", false),
            Probe("gegenpruefer", "Read", "runs/preflight/verify-input.yaml", true),
            Probe("gegenpruefer", "Write", "runs/preflight/verified.yaml", true),
            Probe("gegenpruefer", "Read", "data/preflight.yaml", false),
            Probe("bearbeiter", "Write", "data/preflight.yaml", true),
            Probe("bearbeiter", "Write", "rules/preflight.md", false),
        ) +
            listOf("pruefer", "nachpruefer", "abnahme").flatMap {
                listOf(Probe(it, "Read", "data/preflight.yaml", true), Probe(it, "Write", "data/preflight.yaml", false))
            }

    /** Liefert den absoluten Worktree-Pfad; wirft `IllegalArgumentException` mit allen Abweichungen. */
    fun run(
        root: Path,
        runner: Runner = SystemRunner,
    ): Path {
        require(root.isDirectory()) { "preflight: $root ist kein Verzeichnis" }
        val worktree = root.toRealPath()

        fun git(
            dir: Path,
            vararg args: String,
        ) = runner.run(dir, listOf("git") + args)

        fun gitOk(
            dir: Path,
            vararg args: String,
        ): String {
            val r = git(dir, *args)
            require(r.exit == 0) { "preflight: git ${args.joinToString(" ")} in $dir fehlgeschlagen: ${r.err.trim()}" }
            return r.out.trim()
        }

        val top = Path.of(gitOk(worktree, "rev-parse", "--show-toplevel")).toRealPath()
        require(top == worktree) { "preflight: $worktree ist nicht die Wurzel des Worktrees ($top)" }
        // Der erste Eintrag von `git worktree list` ist der Haupt-Checkout.
        val main = Path.of(gitOk(worktree, "worktree", "list", "--porcelain").lineSequence().first().removePrefix("worktree "))
        require(main.toRealPath() != worktree) {
            "preflight: $worktree ist der Haupt-Checkout. Worktree anlegen: git worktree add --detach <pfad> origin/main"
        }

        val problems = mutableListOf<String>()
        gitOk(worktree, "fetch", "--quiet", "origin", "main")
        val head = gitOk(worktree, "rev-parse", "HEAD")
        val upstream = gitOk(worktree, "rev-parse", "origin/main")
        if (head != upstream) {
            problems += "Stand ${head.take(7)} ist nicht origin/main ${upstream.take(7)}: git -C $worktree checkout --detach origin/main"
        }
        val dirty = gitOk(worktree, "status", "--porcelain")
        if (dirty.isNotEmpty()) problems += "Worktree hat Änderungen:\n$dirty"
        FOLDERS.filterNot { worktree.resolve(it).isDirectory() }.forEach { problems += "Ordner fehlt: $worktree/$it" }
        IGNORED.filter { git(worktree, "check-ignore", "-q", it).exit != 0 }.forEach {
            problems += "Nicht in .gitignore: ${it.removeSuffix("x")}"
        }

        val differing =
            listOf(main, worktree)
                .flatMap { gitOk(it, "ls-files", "--", ".claude", "playbooks").lines() }
                .filter { it.isNotEmpty() }
                .distinct()
                .filter { bytes(main.resolve(it)) != bytes(worktree.resolve(it)) }
        if (differing.isNotEmpty()) {
            problems += "Haupt-Checkout $main weicht ab (${differing.joinToString()}): git -C $main pull --ff-only"
        }
        problems += hookProblems(main, worktree)

        require(problems.isEmpty()) { "preflight: ${problems.size} Probleme\n" + problems.joinToString("\n") { "- $it" } }
        return worktree
    }

    private fun bytes(file: Path) = if (file.isRegularFile()) Files.readAllBytes(file).toList() else null

    private fun hookProblems(
        main: Path,
        worktree: Path,
    ): List<String> {
        val hook = main.resolve(HOOK)
        if (!hook.isRegularFile()) return listOf("Hook fehlt: $hook")
        val inactive =
            PROBES.map { it.profile }.distinct().mapNotNull { profile ->
                val agent = main.resolve(".claude/agents/$profile.md")
                val active = agent.isRegularFile() && "agent-guard.py\" $profile'" in agent.readText()
                if (active) null else "Hook nicht aktiv: $agent ruft agent-guard.py nicht mit Profil $profile auf"
            }
        val wrong =
            PROBES.mapNotNull { probe ->
                val exit = call(hook, main, probe.profile, probe.tool, worktree.resolve(probe.path))
                val expected = if (probe.allowed) 0 else 2
                if (exit == expected) {
                    null
                } else {
                    "Hook-Profil ${probe.profile}: ${probe.tool} ${probe.path} ergibt Exit $exit statt $expected"
                }
            }
        return inactive + wrong
    }

    private fun call(
        hook: Path,
        project: Path,
        profile: String,
        tool: String,
        file: Path,
    ): Int {
        val input = mapOf("tool_name" to tool, "tool_input" to mapOf("file_path" to "$file"), "cwd" to "$project")
        val process =
            ProcessBuilder("python3", "$hook", profile)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .also { it.environment()["CLAUDE_PROJECT_DIR"] = "$project" }
                .start()
        process.outputStream.use { it.write(RunFiles.json.writeValueAsBytes(input)) }
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            throw IOException("Zeitüberschreitung: Hook $hook")
        }
        return process.exitValue()
    }
}
