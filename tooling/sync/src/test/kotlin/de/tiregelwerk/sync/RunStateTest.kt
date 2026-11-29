package de.tiregelwerk.sync

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Instant
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class RunStateTest {
    @TempDir
    lateinit var root: Path

    private val store get() = RunStateStore(root) { Instant.parse("2026-12-07T05:00:00Z") }

    @Test
    fun `erster Aufruf legt Lauf mit allen Schritten pending an und setzt den Schritt`() {
        val s = store.update("r1", "triage", "running", auftrag = "KT aufnehmen")
        assertEquals(RunState.STEPS, s.steps.map { it.id })
        assertEquals("running", s.steps.first { it.id == "triage" }.status)
        assertEquals(RunState.STEPS.size - 1, s.steps.count { it.status == "pending" })
        assertEquals("KT aufnehmen", s.auftrag)
        assertEquals("2026-12-07T05:00:00Z", s.startedAt)
    }

    @Test
    fun `Statuswechsel bleibt erhalten, Notiz und PR bleiben bei Folgeaufrufen`() {
        store.update("r1", "triage", "running")
        store.update("r1", "triage", "done", note = "Modus neu")
        val s = store.update("r1", "pr", "waiting_for_human", pr = "https://github.com/x/y/pull/1")
        assertEquals("done", s.steps.first { it.id == "triage" }.status)
        assertEquals("Modus neu", s.steps.first { it.id == "triage" }.note)
        assertEquals("https://github.com/x/y/pull/1", s.pr)
        assertEquals(s, store.update("r1", "triage", "done"))
    }

    @Test
    fun `Gesamtstatus wird aus den Schritten abgeleitet`() {
        fun overall(vararg status: String) = RunState.overall(status.mapIndexed { i, st -> StepState("s$i", st) })
        assertEquals("pending", overall("pending", "pending"))
        assertEquals("running", overall("done", "pending"))
        assertEquals("running", overall("done", "running", "pending"))
        assertEquals("waiting_for_human", overall("running", "waiting_for_human"))
        assertEquals("failed", overall("waiting_for_human", "failed", "done"))
        assertEquals("done", overall("done", "skipped", "done"))
    }

    @Test
    fun `latest json liegt im Playbook-Format und gleicht state json`() {
        store.update("r1", "triage", "done", note = "ok")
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
        assertThrows<IllegalArgumentException> { store.update("r1", "triage", "fertig") }
        assertFalse(root.resolve("runs").exists())
    }

    @Test
    fun `Lauf-ID mit Pfadanteilen wird abgelehnt`() {
        assertThrows<IllegalArgumentException> { store.update("../x", "triage", "done") }
        assertThrows<IllegalArgumentException> { store.update("", "triage", "done") }
    }
}
