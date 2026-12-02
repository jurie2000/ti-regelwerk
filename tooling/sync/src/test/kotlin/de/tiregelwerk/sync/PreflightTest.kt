package de.tiregelwerk.sync

import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals

/** `preflight` gegen ein Repo mit dem echten `.claude/`, einem Remote und einem Worktree wie im Pflege-Lauf. */
class PreflightTest {
    @TempDir
    lateinit var tmp: Path

    private lateinit var main: Path
    private lateinit var wt: Path

    private fun git(
        dir: Path,
        vararg args: String,
    ) = SystemRunner.run(dir, listOf("git", "-c", "user.name=t", "-c", "user.email=t@t") + args).also { check(it.exit == 0) { it.err } }

    private fun commit(message: String) {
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

    private fun failure(root: Path = wt) = assertThrows<IllegalArgumentException> { Preflight.run(root) }.message!!

    @Test
    fun `frischer Worktree besteht`() {
        assertEquals(wt.toRealPath(), Preflight.run(wt))
    }

    @Test
    fun `Haupt-Checkout und Unterordner werden abgelehnt`() {
        assertContains(failure(main), "ist der Haupt-Checkout")
        assertContains(failure(wt.resolve("data")), "nicht die Wurzel")
    }

    @Test
    fun `veralteter Stand, Änderungen und fehlende Ordner stehen gesammelt in der Meldung`() {
        main.resolve("data/neu.txt").writeText("neu\n")
        commit("weiter")
        wt.resolve("schema/x.txt").deleteExisting()
        wt.resolve("schema").toFile().delete()

        val message = failure()

        assertContains(message, "ist nicht origin/main")
        assertContains(message, "Worktree hat Änderungen")
        assertContains(message, "Ordner fehlt: ${wt.toRealPath()}/schema")
    }

    @Test
    fun `abweichender Haupt-Checkout, inaktiver Hook und falsches Profil werden gemeldet`() {
        val agent = main.resolve(".claude/agents/extractor.md")
        agent.writeText(agent.readText().replace("agent-guard.py\" extractor", "anderes.py\" extractor"))
        val hook = main.resolve(".claude/hooks/agent-guard.py")
        hook.writeText(hook.readText().replace("\"write\": [r\"data/.+\", ", "\"write\": ["))

        val message = failure()

        assertContains(message, "weicht ab (")
        assertContains(message, "Profil extractor")
        assertContains(message, "Hook-Profil bearbeiter: Write data/preflight.yaml ergibt Exit 2 statt 0")
    }
}
