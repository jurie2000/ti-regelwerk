package de.tiregelwerk.sync.vorbereitung

import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/** Ein Repo mit dem echten `.claude/`, einem Remote und einem Worktree wie im Pflege-Lauf. */
abstract class VorbereitungTestBase {
    @TempDir
    lateinit var tmp: Path

    protected lateinit var main: Path
    protected lateinit var wt: Path
    protected lateinit var home: Path

    protected fun git(
        dir: Path,
        vararg args: String,
    ) = SystemRunner.run(dir, listOf("git", "-c", "user.name=t", "-c", "user.email=t@t") + args).also { check(it.exit == 0) { it.err } }

    protected fun commit(message: String) {
        git(main, "add", ".")
        git(main, "commit", "-q", "-m", message)
        git(main, "push", "-q", "origin", "main")
    }

    @BeforeEach
    fun setup() {
        assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor() == 0 }.getOrDefault(false), "python3 fehlt")
        main = tmp.resolve("repo").createDirectories()
        val origin = tmp.resolve("origin.git").createDirectories()
        git(origin, "init", "-q", "--bare")
        git(main, "init", "-q", "-b", "main")
        git(main, "remote", "add", "origin", "$origin")
        // Unabhängig von der globalen core.excludesFile des Rechners.
        git(main, "config", "core.excludesFile", "/dev/null")
        home = tmp.resolve("home").createDirectories()
        listOf(".claude/agents", ".claude/hooks").forEach { Path.of("../../$it").toFile().copyRecursively(main.resolve(it).toFile()) }
        Path.of("../../.gitignore").toFile().copyTo(main.resolve(".gitignore").toFile())
        listOf("data", "schema", "rules", "playbooks", "tooling").forEach {
            main
                .resolve(it)
                .createDirectories()
                .resolve("x.txt")
                .writeText("x\n")
        }
        commit("start")
        wt = tmp.resolve("repo-sync-1")
        git(main, "worktree", "add", "-q", "--detach", "$wt")
    }

    protected fun mainFile(
        name: String,
        content: String,
    ) = main.resolve(name).also { it.parent.createDirectories() }.writeText(content)
}
