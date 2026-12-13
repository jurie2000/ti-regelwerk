package de.tiregelwerk.sync.vorbereitung.umsetzung

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import de.tiregelwerk.sync.copyFixtureData
import de.tiregelwerk.sync.gemeinsam.umsetzung.ProcResult
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunState
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import de.tiregelwerk.sync.run
import de.tiregelwerk.sync.vorbereitung.VorbereitungTestBase
import de.tiregelwerk.sync.vorbereitung.pruefung.Preflight
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PrepareTest : VorbereitungTestBase() {
    private val prepared get() = tmp.toRealPath().resolve("repo-sync-20261207-050000")

    private fun prepare(
        root: Path = main,
        auftrag: Path? = null,
        session: Path? = null,
    ) = Prepare(preflight = Preflight(home = home), clock = { Instant.parse("2026-12-07T05:00:00Z") })
        .run(root, auftrag, session)

    private fun failure(
        root: Path = main,
        auftrag: Path? = null,
        session: Path? = null,
    ) = assertThrows<IllegalArgumentException> { prepare(root, auftrag, session) }.message!!

    private fun state() = jacksonObjectMapper().readValue<RunState>(prepared.resolve("runs/20261207-050000/state.json").readText())

    @Test
    fun `legt Worktree und Laufstatus an, fremde und ignorierte Dateien stören nicht`() {
        mainFile("data/lokal.txt", "x\n")
        mainFile("tooling/sync/build/x.class", "x\n")
        mainFile("tooling/.DS_Store", "x\n")

        val result = prepare()

        assertEquals("Lauf-ID: 20261207-050000\nWorktree: $prepared", result.lines())
        val state = state()
        assertEquals("spec Alle Quellen auf neue Versionen prüfen", state.auftrag)
        assertEquals("2026-12-07T05:00:00Z", state.startedAt)
        assertEquals(RunState.STEPS.map { if (it == "discover") "running" else "pending" }, state.steps.map { it.status })
        assertContains(prepared.resolve("runs/20261207-050000/auftrag.yaml").readText(), "mode: spec")
        // Der Worktree ist losgelöst (--detach): `prepare` legt keinen Branch an, den ein Fehler stehen lassen könnte.
        assertEquals(
            listOf(
                git(main, "branch", "--show-current").out.trim(),
            ),
            git(main, "branch", "--format=%(refname:short)").out.lines().filter {
                it.isNotBlank()
            },
        )
    }

    private fun auftragDatei(yaml: String): Path {
        copyFixtureData(main)
        commit("daten")
        return tmp.resolve("entwurf.yaml").also { it.writeText(yaml) }
    }

    @Test
    fun `übernimmt den Auftrag aus klaeren nach runs und nennt ihn kurz in state json`() {
        val file =
            auftragDatei(
                "mode: korrektur\narea: Fakt stimmt nicht\nkeywords: [alpha, beta, gamma]\nsourceHints: [gemSpec_Beispiel]\nids: [F-BSP-001]\n",
            )

        prepare(auftrag = file)

        assertEquals(file.readText(), prepared.resolve("runs/20261207-050000/auftrag.yaml").readText())
        assertEquals("korrektur F-BSP-001", state().auftrag)
    }

    @Test
    fun `ein ungültiger Auftrag nennt alle Meldungen und den Worktree, legt aber keinen Laufstatus an`() {
        val file = auftragDatei("mode: korrektur\narea: x\nkeywords: [a]\nids: [F-BSP-999]\n")

        val message = failure(auftrag = file)

        assertContains(message, "auftrag.yaml ungültig")
        assertContains(message, "Kennung F-BSP-999 gibt es in data/ nicht")
        assertContains(message, "keywords sind 1, erwartet 3 bis 10")
        assertContains(message, "Worktree $prepared entfernt.")
        assertFalse(prepared.exists())
        assertFalse(git(main, "worktree", "list").out.contains("repo-sync-20261207"))
    }

    @Test
    fun `eine fehlende Auftragsdatei legt nichts an`() {
        assertContains(failure(auftrag = tmp.resolve("gibt-es-nicht.yaml")), "Auftragsdatei")
        assertFalse(prepared.exists())
    }

    @Test
    fun `Steuer- und Formatzeichen im Bereich werden in state json zu Leerzeichen`() {
        val file = auftragDatei("mode: neu\narea: \"a\\nb\\u202Ec\"\nkeywords: [a, b, c]\nsourceHints: []\nids: []\n")

        prepare(auftrag = file)

        assertEquals("neu a b c", state().auftrag)
    }

    @Test
    fun `ein Lesefehler nach dem Anlegen nennt den Worktree und bleibt ein IOException`() {
        val file = auftragDatei("mode: spec\narea: x\nkeywords: []\nsourceHints: []\nids: []\n")
        file.toFile().setReadable(false)
        assumeFalse(Files.isReadable(file), "läuft als root, die Datei bleibt lesbar")

        val e = assertThrows<IOException> { prepare(auftrag = file) }

        assertContains(e.message!!, "Worktree $prepared entfernt.")
        assertFalse(prepared.exists())
        assertFalse(git(main, "worktree", "list").out.contains("repo-sync-20261207"))
    }

    @Test
    fun `der Auftrag in state json hat höchstens 500 Zeichen ohne Steuerzeichen`() {
        val file = auftragDatei("mode: neu\narea: \"${"x".repeat(600)}\"\nkeywords: [a, b, c]\nsourceHints: []\nids: []\n")

        prepare(auftrag = file)

        assertEquals(500, state().auftrag.length)
    }

    @Test
    fun `fehlgeschlagene Startprüfung nennt den Worktree und legt keinen Laufstatus an`() {
        mainFile(".claude/settings.json", "{")

        val message = failure()

        assertContains(message, "Einstellungen nicht lesbar")
        assertContains(message, "Worktree $prepared entfernt.")
        assertFalse(prepared.exists())
        assertFalse(git(main, "worktree", "list").out.contains("repo-sync-20261207"))
    }

    @Test
    fun `scheitert das Entfernen, nennt die Meldung den Worktree und den Befehl`() {
        mainFile(".claude/settings.json", "{")
        val failing = Runner { dir, cmd -> if ("remove" in cmd) ProcResult(1, "", "gesperrt") else SystemRunner.run(dir, cmd) }

        val message =
            assertThrows<IllegalArgumentException> {
                Prepare(failing, Preflight(failing, home = home), clock = { Instant.parse("2026-12-07T05:00:00Z") }).run(main)
            }.message!!

        assertContains(message, "Worktree ohne Laufstatus: $prepared. Entfernen: git -C ${main.toRealPath()} worktree remove --force")
        assertTrue(prepared.exists())
    }

    @Test
    fun `scheitert das Entfernen nach einem IOException, nennt die Meldung den Worktree und den Befehl`() {
        val file = auftragDatei("mode: spec\narea: x\nkeywords: []\nsourceHints: []\nids: []\n")
        file.toFile().setReadable(false)
        assumeFalse(Files.isReadable(file), "läuft als root, die Datei bleibt lesbar")
        val failing = Runner { dir, cmd -> if ("remove" in cmd) ProcResult(1, "", "gesperrt") else SystemRunner.run(dir, cmd) }

        val e =
            assertThrows<IOException> {
                Prepare(failing, Preflight(failing, home = home), clock = { Instant.parse("2026-12-07T05:00:00Z") }).run(main, file)
            }

        assertContains(e.message!!, "Worktree ohne Laufstatus: $prepared. Entfernen: git -C ${main.toRealPath()} worktree remove --force")
    }

    @Test
    fun `jede andere RuntimeException entfernt den Worktree und bleibt unverändert`() {
        val boom = IllegalStateException("kaputt")
        val failing =
            Runner { dir, cmd ->
                if ("ls-files" in cmd &&
                    "--exclude-standard" !in cmd
                ) {
                    throw boom
                } else {
                    SystemRunner.run(dir, cmd)
                }
            }

        val e =
            assertThrows<IllegalStateException> {
                Prepare(failing, Preflight(failing, home = home), clock = { Instant.parse("2026-12-07T05:00:00Z") }).run(main)
            }

        assertEquals(boom, e)
        assertFalse(prepared.exists())
    }

    @Test
    fun `abweichende Sitzung wird an die Startprüfung weitergegeben`() {
        assertContains(failure(session = wt), "nicht im Haupt-Checkout")
        assertFalse(prepared.resolve("runs").exists())
    }

    @Test
    fun `Worktree und Unterordner als root werden abgelehnt`() {
        listOf(wt, main.resolve("data")).forEach {
            assertContains(failure(it), "ist nicht der Haupt-Checkout. Abhilfe: in ${main.toRealPath()} starten")
        }
        assertFalse(prepared.exists())
    }

    @Test
    fun `abweichender Werkzeug-Code und Build-Dateien werden ohne Worktree abgelehnt`() {
        val files = listOf("tooling/x.txt", "gradle/v.toml", "gradle.properties", "buildSrc/a.kts", "build.gradle.kts")
        files.forEach { mainFile(it, "geändert\n") }

        val message = failure()

        files.forEach { assertContains(message, it) }
        assertFalse(prepared.exists())
    }

    @Test
    fun `veralteter Haupt-Checkout wird nach dem fetch abgelehnt`() {
        mainFile("tooling/x.txt", "neu\n")
        commit("weiter")
        git(main, "reset", "-q", "--hard", "HEAD~1")
        git(main, "update-ref", "refs/remotes/origin/main", "HEAD")

        assertContains(failure(), "tooling/x.txt")
        assertFalse(prepared.exists())
    }

    @Test
    fun `gescheiterter fetch und worktree add werden gemeldet`() {
        prepared.createDirectories().resolve("belegt").writeText("x")
        assertContains(failure(), "prepare: git worktree add")
        assertFalse(prepared.resolve("runs").exists())

        git(main, "remote", "set-url", "origin", "${tmp.resolve("weg")}")
        assertContains(failure(), "Abhilfe: Netz, Remote origin")
    }

    @Test
    fun `der Befehl prepare liest --auftrag-datei, das alte --auftrag ist ein falscher Aufruf`() {
        val err = ByteArrayOutputStream()
        val missing = tmp.resolve("fehlt.yaml")

        val exit =
            run(listOf("prepare", "--root", "$main", "--auftrag-datei", "$missing"), PrintStream(ByteArrayOutputStream()), PrintStream(err))

        assertEquals(1, exit)
        assertContains(err.toString(), "Auftragsdatei")
        val old =
            run(
                listOf("prepare", "--root", "$main", "--auftrag", "spec"),
                PrintStream(ByteArrayOutputStream()),
                PrintStream(ByteArrayOutputStream()),
            )
        assertEquals(2, old)
    }

    @Test
    fun `der Befehl prepare meldet Fehler mit Exit 1`() {
        mainFile("tooling/x.txt", "geändert\n")
        val err = ByteArrayOutputStream()

        val exit = run(listOf("prepare", "--root", "$main"), PrintStream(ByteArrayOutputStream()), PrintStream(err))

        assertEquals(1, exit)
        assertContains(err.toString(), "tooling/x.txt")
    }
}
