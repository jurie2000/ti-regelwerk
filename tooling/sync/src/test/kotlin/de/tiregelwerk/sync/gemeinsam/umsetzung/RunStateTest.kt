package de.tiregelwerk.sync.gemeinsam.umsetzung

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import de.tiregelwerk.sync.run
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Instant
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class RunStateTest {
    @TempDir
    lateinit var root: Path

    private val store get() = RunStateStore(root) { Instant.parse("2026-12-07T05:00:00Z") }

    @Test
    fun `erster Aufruf legt Lauf mit allen Schritten pending an und setzt den Schritt`() {
        val s = store.update("r1", "discover", "running", auftrag = "KT aufnehmen")
        assertEquals(RunState.STEPS, s.steps.map { it.id })
        assertEquals("running", s.steps.first { it.id == "discover" }.status)
        assertEquals(RunState.STEPS.size - 1, s.steps.count { it.status == "pending" })
        assertEquals("KT aufnehmen", s.auftrag)
        assertEquals("2026-12-07T05:00:00Z", s.startedAt)
    }

    @Test
    fun `Statuswechsel bleibt erhalten, Notiz und PR bleiben bei Folgeaufrufen`() {
        store.update("r1", "discover", "running")
        store.update("r1", "discover", "done", note = "Modus neu")
        val s = store.update("r1", "pr", "waiting_for_human", pr = "https://github.com/x/y/pull/1")
        assertEquals("done", s.steps.first { it.id == "discover" }.status)
        assertEquals("Modus neu", s.steps.first { it.id == "discover" }.note)
        assertEquals("https://github.com/x/y/pull/1", s.pr)
        assertEquals(s, store.update("r1", "discover", "done"))
    }

    @Test
    fun `rest skipped beendet den Lauf und lässt frühere Schritte stehen`() {
        store.update("r1", "fetch", "done")
        val args = listOf("run-state", "--run", "r1", "--step", "verify", "--status", "done", "--root", root.toString())
        val sink = java.io.PrintStream(java.io.ByteArrayOutputStream())
        assertEquals(1, run(args + listOf("--rest", "done"), sink, sink))
        assertEquals(0, run(args + listOf("--rest", "skipped"), sink, sink))
        val s = jacksonObjectMapper().readValue<RunState>(root.resolve("runs/r1/state.json").toFile())
        val status = s.steps.associate { it.id to it.status }
        assertEquals("pending", status["discover"])
        assertEquals("done", status["fetch"])
        assertEquals("done", status["verify"])
        assertEquals(RunState.STEPS.drop(6).map { "skipped" }, s.steps.drop(6).map { it.status })
        RunState.STEPS.take(6).forEach { store.update("r1", it, "done") }
        assertEquals("done", store.update("r1", "verify", "done", skipRest = true).status)
    }

    @Test
    fun `rest skipped überschreibt spätere gemeldete Schritte nicht`() {
        store.update("r1", "pr", "waiting_for_human")
        val s = store.update("r1", "verify", "done", skipRest = true)
        val status = s.steps.associate { it.id to it.status }
        assertEquals("waiting_for_human", status["pr"])
        assertEquals("skipped", status["review"])
        assertEquals("waiting_for_human", s.status)
    }

    @Test
    fun `rest skipped ohne done wird abgelehnt und schreibt nichts`() {
        assertThrows<IllegalArgumentException> { store.update("r1", "verify", "failed", skipRest = true) }
        assertFalse(root.resolve("runs").exists())
    }

    @Test
    fun `Gesamtstatus liefert genau die Werte aus OVERALL_STATUSES`() {
        val results =
            RunState.STEP_STATUSES.flatMap { a ->
                RunState.STEP_STATUSES.map { b -> RunState.overall(listOf(StepState("a", a), StepState("b", b))) }
            }
        assertEquals(RunState.OVERALL_STATUSES.toSet(), results.toSet())
    }

    @Test
    fun `Gesamtstatus wird aus den Schritten abgeleitet`() {
        fun overall(vararg status: String) = RunState.overall(status.mapIndexed { i, st -> StepState("s$i", st) })
        assertEquals("running", overall("pending", "pending"))
        assertEquals("running", overall("done", "pending"))
        assertEquals("running", overall("done", "running", "pending"))
        assertEquals("waiting_for_human", overall("running", "waiting_for_human"))
        assertEquals("failed", overall("waiting_for_human", "failed", "done"))
        assertEquals("done", overall("done", "skipped", "done"))
    }

    @Test
    fun `latest json liegt im Playbook-Format und gleicht state json`() {
        store.update("r1", "discover", "done", note = "ok")
        val latest = jacksonObjectMapper().readTree(root.resolve("runs/latest.json").toFile())
        assertEquals(setOf("runId", "startedAt", "auftrag", "steps", "status"), latest.fieldNames().asSequence().toSet())
        assertEquals(setOf("id", "status", "note"), latest["steps"][0].fieldNames().asSequence().toSet())
        assertEquals(setOf("id", "status"), latest["steps"][1].fieldNames().asSequence().toSet())
        assertEquals(root.resolve("runs/r1/state.json").readText(), root.resolve("runs/latest.json").readText())
        assertEquals("r1", jacksonObjectMapper().readValue<RunState>(root.resolve("runs/latest.json").toFile()).runId)
    }

    @Test
    fun `unbekannter Schritt oder Status wird abgelehnt und schreibt nichts`() {
        assertThrows<IllegalArgumentException> { store.update("r1", "gibt-es-nicht", "done") }
        assertThrows<IllegalArgumentException> { store.update("r1", "discover", "fertig") }
        assertFalse(root.resolve("runs").exists())
    }

    @Test
    fun `Lauf-ID mit Pfadanteilen wird abgelehnt`() {
        assertThrows<IllegalArgumentException> { store.update("../x", "discover", "done") }
        assertThrows<IllegalArgumentException> { store.update("", "discover", "done") }
    }

    @Test
    fun `Notiz und PR lassen sich überschreiben, Auftrag und Start bleiben`() {
        store.update("r1", "discover", "done", note = "alt", pr = "https://github.com/x/y/pull/1", auftrag = "A")
        val s = store.update("r1", "discover", "done", note = "neu", pr = "https://github.com/x/y/pull/2")
        assertEquals("neu", s.steps.first { it.id == "discover" }.note)
        assertEquals("https://github.com/x/y/pull/2", s.pr)
        assertEquals("A", s.auftrag)
        assertEquals("2026-12-07T05:00:00Z", s.startedAt)
    }

    @Test
    fun `abweichender Auftrag bei bestehendem Lauf wird abgelehnt`() {
        store.update("r1", "discover", "done", auftrag = "A")
        assertThrows<IllegalArgumentException> { store.update("r1", "fetch", "done", auftrag = "B") }
    }

    @Test
    fun `latest json zeigt den zuletzt gemeldeten Lauf`() {
        store.update("r1", "discover", "done")
        store.update("r2", "discover", "failed")
        assertEquals("r2", jacksonObjectMapper().readTree(root.resolve("runs/latest.json").toFile())["runId"].asText())
    }

    @Test
    fun `abgelehnter Aufruf lässt bestehende Dateien unverändert`() {
        store.update("r1", "discover", "done")
        val before = root.resolve("runs/r1/state.json").readText() to root.resolve("runs/latest.json").readText()
        assertThrows<IllegalArgumentException> { store.update("r1", "fetch", "fertig") }
        assertEquals(before, root.resolve("runs/r1/state.json").readText() to root.resolve("runs/latest.json").readText())
    }

    @Test
    fun `fehlender Schritt im Bestand wird abgelehnt`() {
        store.update("r1", "discover", "done")
        val f = root.resolve("runs/r1/state.json")
        f.writeText(f.readText().replace("\"fetch\"", "\"anders\""))
        assertThrows<IllegalArgumentException> { store.update("r1", "fetch", "done") }
    }

    @Test
    fun `Gesamtstatus in Grenzfällen`() {
        fun overall(vararg status: String) = RunState.overall(status.mapIndexed { i, st -> StepState("s$i", st) })
        assertEquals("done", overall("skipped", "skipped"))
        assertEquals("running", overall("skipped", "pending"))
        assertEquals("failed", overall("failed", "pending"))
        assertEquals("waiting_for_human", overall("waiting_for_human", "pending", "done"))
    }

    @Test
    fun `Lauf-ID Grenzen`() {
        store.update("a".repeat(64), "discover", "done")
        assertThrows<IllegalArgumentException> { store.update("a".repeat(65), "discover", "done") }
        assertThrows<IllegalArgumentException> { store.update(".x", "discover", "done") }
        assertThrows<IllegalArgumentException> { store.update("a b", "discover", "done") }
        assertThrows<IllegalArgumentException> { store.update("latest.json", "discover", "done") }
    }
}
