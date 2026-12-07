package de.tiregelwerk.sync.vorbereitung.umsetzung

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunState
import de.tiregelwerk.sync.run
import de.tiregelwerk.sync.vorbereitung.VorbereitungTestBase
import de.tiregelwerk.sync.vorbereitung.pruefung.Preflight
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.io.PrintStream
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
        auftrag: String = "spec gemSpec_KT",
        session: Path? = null,
    ) = Prepare(preflight = Preflight(home = home), clock = { Instant.parse("2026-12-07T05:00:00Z") })
        .run(root, auftrag, session)

    private fun failure(
        root: Path = main,
        auftrag: String = "",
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
        assertEquals("spec gemSpec_KT", state.auftrag)
        assertEquals("2026-12-07T05:00:00Z", state.startedAt)
        assertEquals(RunState.STEPS.map { if (it == "triage") "running" else "pending" }, state.steps.map { it.status })
    }

    @Test
    fun `Auftrag mit 500 Zeichen ist erlaubt, länger oder mit Steuerzeichen legt nichts an`() {
        listOf("a\nb", "x".repeat(501)).forEach { assertContains(failure(auftrag = it), "Ungültiger Auftrag") }
        assertFalse(prepared.exists())
        prepare(auftrag = "x".repeat(500))
        assertTrue(prepared.exists())
    }

    @Test
    fun `fehlgeschlagene Startprüfung nennt den Worktree und legt keinen Laufstatus an`() {
        mainFile(".claude/settings.json", "{")

        val message = failure()

        assertContains(message, "Einstellungen nicht lesbar")
        assertContains(message, "Worktree ohne Laufstatus: $prepared. Entfernen: git -C ${main.toRealPath()} worktree remove")
        assertFalse(prepared.resolve("runs").exists())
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
    fun `der Befehl prepare meldet Fehler mit Exit 1`() {
        mainFile("tooling/x.txt", "geändert\n")
        val err = ByteArrayOutputStream()

        val exit = run(listOf("prepare", "--root", "$main"), PrintStream(ByteArrayOutputStream()), PrintStream(err))

        assertEquals(1, exit)
        assertContains(err.toString(), "tooling/x.txt")
    }
}
