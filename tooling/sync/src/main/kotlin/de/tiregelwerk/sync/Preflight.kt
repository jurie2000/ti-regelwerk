package de.tiregelwerk.sync

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/**
 * `preflight`: Vorbedingungen eines Pflege-Laufs, bevor ein Agent startet. Prüft Worktree-Pfad, Stand gegenüber
 * `origin/main`, Ordner, Sitzungsverzeichnis, Gleichstand mit dem Haupt-Checkout (von dort kommen Agents, Skills und
 * Hook), abgeschaltete Hooks und ob der Hook mit den erwarteten Profilen antwortet. Ändert nichts außer `git fetch`;
 * Abweichungen stehen gesammelt in der Meldung.
 */
class Preflight(
    private val runner: Runner = SystemRunner,
    private val home: Path = Path.of(System.getProperty("user.home")),
    private val hookTimeout: Duration = Duration.ofSeconds(30),
) {
    private class Checkouts(
        val worktree: Path,
        val main: Path,
    )

    /** Ein Aufruf des Hooks mit erwartetem Ergebnis; [path] relativ zum Worktree. */
    private class Probe(
        val profile: String,
        val tool: String,
        val path: String,
        val allowed: Boolean,
    )

    /**
     * Liefert den absoluten Worktree-Pfad; wirft `IllegalArgumentException` mit allen Abweichungen. [session] ist das
     * Verzeichnis der Claude-Sitzung (`CLAUDE_PROJECT_DIR`); ohne Angabe gilt der Haupt-Checkout.
     */
    fun run(
        root: Path,
        session: Path? = null,
    ): Path {
        val c = checkouts(root)
        val problems =
            standProblems(c.worktree) +
                folderProblems(c.worktree) +
                ignoreProblems(c.worktree) +
                sessionProblems(c.main, session) +
                sharedProblems(c) +
                untrackedProblems(c.main) +
                settingsProblems(c.main) +
                hookProblems(c)
        require(problems.isEmpty()) { "preflight: ${problems.size} Probleme\n" + problems.joinToString("\n") { "- $it" } }
        return c.worktree
    }

    private fun checkouts(root: Path): Checkouts {
        require(root.isDirectory()) {
            "preflight: $root ist kein Verzeichnis. Abhilfe: --root mit dem absoluten Worktree-Pfad angeben"
        }
        val worktree = root.toRealPath()
        val top = Path.of(gitOk(worktree, "rev-parse", "--show-toplevel")).toRealPath()
        require(top == worktree) {
            "preflight: $worktree ist nicht die Wurzel des Worktrees. Abhilfe: --root $top"
        }
        // Der erste Eintrag von `git worktree list` ist der Haupt-Checkout.
        val first = gitOk(worktree, "worktree", "list", "--porcelain").lineSequence().first()
        val main = Path.of(first.removePrefix("worktree ")).toRealPath()
        require(main != worktree) {
            "preflight: $worktree ist der Haupt-Checkout. Worktree anlegen: git worktree add --detach <pfad> origin/main"
        }
        return Checkouts(worktree, main)
    }

    private fun git(
        dir: Path,
        vararg args: String,
    ): ProcResult =
        try {
            runner.run(dir, listOf("git") + args)
        } catch (e: IOException) {
            ProcResult(NOT_RUN, "", e.message.orEmpty())
        }

    private fun gitOk(
        dir: Path,
        vararg args: String,
    ): String {
        val r = git(dir, *args)
        require(r.exit == 0) {
            "preflight: git ${args.joinToString(" ")} in $dir fehlgeschlagen: ${r.err.trim()}. " +
                "Abhilfe: git installiert und $dir ein intaktes Git-Verzeichnis? Befehl dort von Hand ausführen"
        }
        return r.out.trim()
    }

    private fun standProblems(worktree: Path): List<String> {
        val problems = mutableListOf<String>()
        val fetch = git(worktree, "fetch", "--quiet", "origin", "main")
        if (fetch.exit != 0) {
            problems += "git fetch origin main in $worktree fehlgeschlagen: ${fetch.err.trim()}. " +
                "Abhilfe: Netz, Remote origin und Zugangsdaten prüfen"
        }
        val head = gitOk(worktree, "rev-parse", "HEAD")
        val upstream = gitOk(worktree, "rev-parse", "origin/main")
        if (head != upstream) {
            problems += "Stand ${head.take(7)} ist nicht origin/main ${upstream.take(7)}: git -C $worktree checkout --detach origin/main"
        }
        val dirty = gitOk(worktree, "status", "--porcelain")
        if (dirty.isNotEmpty()) {
            problems += "Worktree hat Änderungen (Abhilfe: sichern oder verwerfen, sonst neuen Worktree anlegen):\n$dirty"
        }
        return problems
    }

    private fun folderProblems(worktree: Path) =
        FOLDERS.filterNot { worktree.resolve(it).isDirectory() }.map {
            "Ordner fehlt: $worktree/$it. Abhilfe: neuen Worktree von origin/main anlegen"
        }

    private fun ignoreProblems(worktree: Path) =
        IGNORED.mapNotNull { folder ->
            val r = git(worktree, "check-ignore", "-q", "$folder/x")
            when (r.exit) {
                0 -> null
                1 -> "Nicht in .gitignore: $folder/. Abhilfe: Eintrag in .gitignore per PR ergänzen"
                else -> "git check-ignore $folder/ fehlgeschlagen: ${r.err.trim()}. Abhilfe: Befehl in $worktree von Hand ausführen"
            }
        }

    private fun sessionProblems(
        main: Path,
        session: Path?,
    ): List<String> {
        if (session == null || (session.isDirectory() && session.toRealPath() == main)) return emptyList()
        return listOf(
            "Sitzung läuft in $session, nicht im Haupt-Checkout $main; Agents und Hook kämen von dort. " +
                "Abhilfe: Sitzung in $main starten",
        )
    }

    private fun sharedProblems(c: Checkouts): List<String> {
        val differing =
            listOf(c.main, c.worktree)
                .flatMap { files(it) }
                .distinct()
                .filter { bytes(c.main.resolve(it)) != bytes(c.worktree.resolve(it)) }
        if (differing.isEmpty()) return emptyList()
        return listOf(
            "Haupt-Checkout ${c.main} weicht ab (${differing.joinToString()}): git -C ${c.main} pull --ff-only, " +
                "lokale Änderungen vorher sichern",
        )
    }

    /** `-z`: ohne die Option stehen Pfade mit Umlauten maskiert in der Ausgabe und gälten als beidseits fehlend. */
    private fun files(
        dir: Path,
        vararg options: String,
    ) = gitOk(dir, "ls-files", "-z", *options, "--", ".claude", "playbooks").split('\u0000').filter { it.isNotEmpty() }

    private fun bytes(file: Path) = if (file.isRegularFile()) Files.readAllBytes(file).toList() else null

    /** Unversionierte (auch ignorierte) Dateien wirken in der Sitzung, fehlen aber im Vergleich der versionierten. */
    private fun untrackedProblems(main: Path): List<String> {
        val untracked = files(main, "--others").map { main.resolve(it) }.filterNot { it.name == ".DS_Store" || isSettings(it) }
        if (untracked.isEmpty()) return emptyList()
        return listOf("Unversionierte Dateien im Haupt-Checkout: ${untracked.joinToString()}. Abhilfe: entfernen oder per PR aufnehmen")
    }

    private fun isSettings(file: Path) = file.name.startsWith("settings") && file.name.endsWith(".json")

    private fun settingsProblems(main: Path): List<String> {
        val project = listOf("settings.json", "settings.local.json").map { main.resolve(".claude/$it") }
        // listOf: Path ist selbst Iterable, `project + path` hängte die Bestandteile an.
        return (project + listOf(home.resolve(".claude/settings.json"))).filter { it.isRegularFile() }.mapNotNull { file ->
            try {
                if (RunFiles.json.readTree(file.toFile())["disableAllHooks"]?.asBoolean() == true) {
                    "Hooks abgeschaltet: disableAllHooks in $file. Abhilfe: Eintrag entfernen"
                } else {
                    null
                }
            } catch (e: IOException) {
                "Einstellungen nicht lesbar: $file (${e.javaClass.simpleName}). Abhilfe: JSON korrigieren"
            }
        }
    }

    private fun hookProblems(c: Checkouts): List<String> {
        val hook = c.main.resolve(HOOK)
        if (!hook.isRegularFile()) return listOf("Hook fehlt: $hook. Abhilfe: git -C ${c.main} pull --ff-only")
        val settings = c.main.resolve(".claude/settings.json")
        val unwired =
            if (guardWired(settings)) {
                emptyList()
            } else {
                listOf("Hook nicht aktiv: $settings ruft agent-guard.py nicht mit --nach-agent auf. Abhilfe: mit origin/main vergleichen")
            }
        val missing =
            PROBES
                .map { c.main.resolve(".claude/agents/${it.profile}.md") }
                .distinct()
                .filterNot { it.isRegularFile() }
                .map { "Agent-Datei fehlt: $it. Abhilfe: git -C ${c.main} pull --ff-only" }
        return unwired + missing + PROBES.mapNotNull { probeProblem(hook, c.main, c.worktree, it) }
    }

    private fun guardWired(settings: Path): Boolean {
        val entries =
            try {
                RunFiles.json
                    .readTree(settings.toFile())
                    .path("hooks")
                    .path("PreToolUse")
            } catch (_: IOException) {
                return false
            }
        return entries.any { entry ->
            entry.path("matcher").asText() == MATCHER && entry.path("hooks").any { it.path("command").asText() == COMMAND }
        }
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
        val input =
            mapOf(
                "agent_type" to probe.profile,
                "tool_name" to probe.tool,
                "tool_input" to mapOf("file_path" to "$file"),
                "cwd" to "$project",
            )
        val err = Files.createTempFile("preflight-hook", ".txt")
        try {
            val process =
                ProcessBuilder("python3", "$hook", "--nach-agent")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(err.toFile())
                    .also { it.environment()["CLAUDE_PROJECT_DIR"] = "$project" }
                    .start()
            try {
                process.outputStream.use { it.write(RunFiles.json.writeValueAsBytes(input)) }
            } catch (_: IOException) {
                // Broken pipe: Der Hook endete, ohne stdin zu lesen; Exit-Code und stderr sagen, warum.
            }
            if (!process.waitFor(hookTimeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                throw IOException("Zeitüberschreitung nach ${hookTimeout.toMillis()} ms: Hook $hook in $project")
            }
            return ProcResult(process.exitValue(), "", Files.readString(err))
        } finally {
            Files.deleteIfExists(err)
        }
    }

    private companion object {
        const val HOOK = ".claude/hooks/agent-guard.py"
        const val MATCHER = "Bash|Write|Edit|NotebookEdit|Read|Grep|Glob"
        const val COMMAND = "python3 \"\$CLAUDE_PROJECT_DIR/.claude/hooks/agent-guard.py\" --nach-agent"
        const val NOT_RUN = -1
        const val MAX_STDERR = 300
        val FOLDERS = listOf("data", "schema", "rules", "playbooks", "tooling", ".claude")
        val IGNORED = listOf("runs", "review", ".herdr")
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
                }
    }
}
