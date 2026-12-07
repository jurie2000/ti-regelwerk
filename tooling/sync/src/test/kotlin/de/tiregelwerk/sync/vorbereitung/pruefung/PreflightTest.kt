package de.tiregelwerk.sync.vorbereitung.pruefung

import de.tiregelwerk.sync.gemeinsam.umsetzung.ProcResult
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import de.tiregelwerk.sync.vorbereitung.umsetzung.Prepare
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `preflight` gegen ein Repo mit dem echten `.claude/`, einem Remote und einem Worktree wie im Pflege-Lauf. */
class PreflightTest {
    @TempDir
    lateinit var tmp: Path

    private lateinit var main: Path
    private lateinit var wt: Path
    private lateinit var home: Path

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

    private fun preflight(
        root: Path = wt,
        session: Path? = null,
        hookTimeout: Duration = Duration.ofSeconds(30),
    ) = Preflight(home = home, hookTimeout = hookTimeout).run(root, session)

    private fun failure(
        root: Path = wt,
        session: Path? = null,
    ) = assertThrows<IllegalArgumentException> { preflight(root, session) }.message!!

    private fun mainFile(
        name: String,
        content: String,
    ) = main.resolve(name).also { it.parent.createDirectories() }.writeText(content)

    private fun hook(content: String) = mainFile(".claude/hooks/agent-guard.py", content)

    @Test
    fun `frischer Worktree besteht, auch mit Sitzung im Haupt-Checkout`() {
        assertEquals(wt.toRealPath(), preflight())
        assertEquals(wt.toRealPath(), preflight(session = main))
    }

    @Test
    fun `Haupt-Checkout, Unterordner und fehlendes Verzeichnis werden mit Abhilfe abgelehnt`() {
        assertContains(failure(main), "ist der Haupt-Checkout. Worktree anlegen")
        assertContains(failure(wt.resolve("data")), "Abhilfe: --root ${wt.toRealPath()}")
        assertContains(failure(tmp.resolve("fehlt")), "ist kein Verzeichnis. Abhilfe")
        assertContains(failure(home), "git rev-parse --show-toplevel in ${home.toRealPath()} fehlgeschlagen")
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
    fun `fetch-Fehler wird gesammelt, die übrigen Prüfungen laufen`() {
        git(main, "remote", "set-url", "origin", "${tmp.resolve("weg")}")
        wt.resolve("neu.txt").writeText("x\n")

        val message = failure()

        assertContains(message, "git fetch origin main in ${wt.toRealPath()} fehlgeschlagen")
        assertContains(message, "Abhilfe: Netz, Remote origin")
        assertContains(message, "Worktree hat Änderungen")
    }

    @Test
    fun `fehlender Ignore-Eintrag wird gemeldet`() {
        main.resolve(".gitignore").writeText("runs/\nreview/\n")
        commit("ohne herdr")
        git(wt, "checkout", "-q", "--detach", "origin/main")

        assertContains(failure(), "Nicht in .gitignore: .herdr/. Abhilfe")
    }

    @Test
    fun `Fehler von check-ignore wird nicht als fehlender Eintrag gemeldet`() {
        val runner =
            Runner { dir, cmd ->
                if ("check-ignore" in cmd) ProcResult(128, "", "defekt") else SystemRunner.run(dir, cmd)
            }

        val message = assertThrows<IllegalArgumentException> { Preflight(runner, home).run(wt) }.message!!

        assertContains(message, "git check-ignore runs/ fehlgeschlagen: defekt. Abhilfe")
        assertFalse("Nicht in .gitignore" in message)
    }

    @Test
    fun `abweichende Sitzung wird gemeldet`() {
        assertContains(failure(session = wt), "nicht im Haupt-Checkout ${main.toRealPath()}")
        assertContains(failure(session = tmp.resolve("fehlt")), "Abhilfe: Sitzung in")
    }

    @Test
    fun `abweichende Dateien in playbooks und mit Umlaut werden gemeldet`() {
        mainFile(".claude/prüfung.md", "alt\n")
        commit("umlaut")
        git(wt, "checkout", "-q", "--detach", "origin/main")
        mainFile(".claude/prüfung.md", "neu\n")
        mainFile("playbooks/x.txt", "neu\n")

        val message = failure()

        assertContains(message, ".claude/prüfung.md")
        assertContains(message, "playbooks/x.txt")
    }

    @Test
    fun `unversionierte Dateien im Haupt-Checkout werden gemeldet, harmlose Einstellungen nicht`() {
        mainFile(".claude/settings.local.json", "{\"permissions\": {}}")
        mainFile(".claude/.DS_Store", "x")
        assertEquals(wt.toRealPath(), preflight())
        mainFile(".claude/agents/fremd.md", "x\n")
        assertContains(failure(), "Unversionierte Dateien im Haupt-Checkout: ${main.toRealPath()}/.claude/agents/fremd.md")
    }

    @Test
    fun `disableAllHooks im Projekt und im Benutzerverzeichnis wird gemeldet`() {
        mainFile(".claude/settings.local.json", "{\"disableAllHooks\": true}")
        home
            .resolve(".claude")
            .createDirectories()
            .resolve("settings.json")
            .writeText("{\"disableAllHooks\": true}")

        val message = failure()

        assertContains(message, "disableAllHooks in ${main.toRealPath()}/.claude/settings.local.json")
        assertContains(message, "disableAllHooks in $home/.claude/settings.json")
    }

    @Test
    fun `defekte Einstellungen werden gemeldet`() {
        mainFile(".claude/settings.json", "{")
        assertContains(failure(), "Einstellungen nicht lesbar")
    }

    @Test
    fun `inaktiver Hook, fehlende Agent-Datei und zu enges Profil werden gemeldet`() {
        val agent = main.resolve(".claude/agents/extractor.md")
        agent.writeText(agent.readText().replace("agent-guard.py\" extractor", "anderes.py\" extractor"))
        main.resolve(".claude/agents/abnahme.md").deleteExisting()
        val hook = main.resolve(".claude/hooks/agent-guard.py")
        hook.writeText(hook.readText().replace("\"write\": [r\"data/.+\", ", "\"write\": ["))

        val message = failure()

        assertContains(message, "weicht ab (")
        assertContains(message, "extractor.md ruft agent-guard.py nicht mit Profil extractor auf")
        assertContains(message, "abnahme.md ruft agent-guard.py nicht mit Profil abnahme auf")
        assertContains(message, "Hook-Profil bearbeiter: Write data/preflight.yaml ergibt Exit 2 statt 0")
    }

    @Test
    fun `zu großzügiger Hook wird je Profil gemeldet`() {
        hook("import sys\nsys.stdin.read()\n")
        val message = failure()
        listOf("extractor", "gegenpruefer", "bearbeiter", "pruefer", "abnahme").forEach {
            assertTrue(Regex("Hook-Profil $it: \\w+ \\S+ ergibt Exit 0 statt 2").containsMatchIn(message), "$it: $message")
        }
    }

    @Test
    fun `stderr des Hooks steht gekürzt in der Meldung, auch wenn er stdin nicht liest`() {
        hook("import sys\nsys.stderr.write('kaputt ' + 'x' * 1000)\nsys.exit(1)\n")
        val message = failure()
        assertContains(message, "ergibt Exit 1 statt 0 (kaputt x")
        assertFalse("x".repeat(400) in message)
    }

    @Test
    fun `Zeitüberschreitung des Hooks wird je Aufruf mit Dauer und Verzeichnis gemeldet`() {
        hook("import time\ntime.sleep(30)\n")
        val message =
            assertThrows<IllegalArgumentException> { preflight(hookTimeout = Duration.ofMillis(100)) }.message!!
        assertContains(message, "Zeitüberschreitung nach 100 ms")
        assertContains(message, "in ${main.toRealPath()}")
        assertContains(message, "Hook-Profil abnahme")
    }

    private fun prepare() =
        Prepare(preflight = Preflight(home = home), clock = { Instant.parse("2026-12-07T05:00:00Z") })
            .run(main, "spec gemSpec_KT")

    private val prepared get() = tmp.toRealPath().resolve("repo-sync-20261207-050000")

    @Test
    fun `prepare legt Worktree und Laufstatus an`() {
        val result = prepare()

        assertEquals("20261207-050000", result.runId)
        assertEquals(prepared, result.worktree)
        assertContains(prepared.resolve("runs/20261207-050000/state.json").readText(), "spec gemSpec_KT")
    }

    @Test
    fun `prepare legt bei fehlgeschlagener Startprüfung keinen Laufstatus an`() {
        mainFile(".claude/settings.json", "{")

        assertContains(assertThrows<IllegalArgumentException> { prepare() }.message!!, "Einstellungen nicht lesbar")
        assertTrue(prepared.exists())
        assertFalse(prepared.resolve("runs").exists())
    }

    @Test
    fun `prepare lehnt abweichenden Werkzeug-Code ohne Worktree ab`() {
        mainFile("tooling/x.txt", "geändert\n")
        mainFile("tooling/neu.kt", "x\n")

        val message = assertThrows<IllegalArgumentException> { prepare() }.message!!

        assertContains(message, "tooling/x.txt, tooling/neu.kt")
        assertFalse(prepared.exists())
    }

    @Test
    fun `fehlender Hook wird gemeldet`() {
        main.resolve(".claude/hooks/agent-guard.py").deleteExisting()
        assertContains(failure(), "Hook fehlt:")
    }

    @Test
    fun `nicht startbares git nennt Befehl, Verzeichnis und Abhilfe`() {
        val runner = Runner { _, _ -> throw IOException("kein git") }
        val message = assertThrows<IllegalArgumentException> { Preflight(runner, home).run(wt) }.message!!
        assertContains(message, "git rev-parse --show-toplevel in ${wt.toRealPath()} fehlgeschlagen: kein git. Abhilfe")
    }
}
