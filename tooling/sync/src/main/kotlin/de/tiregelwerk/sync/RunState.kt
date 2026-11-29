package de.tiregelwerk.sync

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlin.io.path.exists

/** Ein Schritt im Lauf: `id` aus [RunState.STEPS], `status` aus [RunState.STATUSES]. */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class StepState(
    val id: String,
    val status: String,
    val note: String? = null,
)

/** Inhalt von `runs/<id>/state.json` und `runs/latest.json` (Format: `playbooks/spec-sync.yaml`, `laufstatus`). */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class RunState(
    val runId: String,
    val startedAt: String,
    val auftrag: String,
    val steps: List<StepState>,
    val status: String,
    val pr: String? = null,
) {
    companion object {
        /** Schritte in Reihenfolge, nach Abschnitt 4.1 von `docs/001-pflege.md`. */
        val STEPS =
            listOf(
                "triage",
                "discover",
                "scope",
                "sources-check",
                "sections",
                "extract",
                "verify",
                "propose",
                "validate",
                "pr",
            )
        val STATUSES = listOf("pending", "running", "done", "failed", "waiting_for_human", "skipped")

        fun new(
            runId: String,
            auftrag: String,
            now: Instant,
        ) = RunState(runId, now.toString(), auftrag, STEPS.map { StepState(it, "pending") }, "pending")

        /** Gesamtstatus aus den Schritten: `failed` vor `waiting_for_human` vor `running`; alles erledigt = `done`. */
        fun overall(steps: List<StepState>): String {
            val s = steps.map { it.status }.toSet()
            return when {
                "failed" in s -> "failed"
                "waiting_for_human" in s -> "waiting_for_human"
                "running" in s -> "running"
                s == setOf("pending") -> "pending"
                "pending" in s -> "running"
                else -> "done"
            }
        }
    }
}

/** Liest und schreibt den Laufstatus unter `<root>/runs/`. */
class RunStateStore(
    private val root: Path,
    private val clock: () -> Instant = Instant::now,
) {
    private val json: ObjectMapper = jacksonObjectMapper().enable(SerializationFeature.INDENT_OUTPUT)

    /** Setzt [step] auf [status]; legt den Lauf beim ersten Aufruf an. Unbekannte Schritte oder Status: Fehler. */
    fun update(
        runId: String,
        step: String,
        status: String,
        note: String? = null,
        pr: String? = null,
        auftrag: String = "",
    ): RunState {
        require(RUN_ID.matches(runId)) { "Ungültige Lauf-ID: $runId" }
        require(step in RunState.STEPS) { "Unbekannter Schritt: $step (erlaubt: ${RunState.STEPS.joinToString()})" }
        require(status in RunState.STATUSES) {
            "Unbekannter Status: $status (erlaubt: ${RunState.STATUSES.joinToString()})"
        }
        val file = root.resolve("runs/$runId/state.json")
        val old = if (file.exists()) json.readValue<RunState>(file.toFile()) else RunState.new(runId, auftrag, clock())
        val steps = old.steps.map { if (it.id == step) StepState(step, status, note ?: it.note) else it }
        val state = old.copy(steps = steps, status = RunState.overall(steps), pr = pr ?: old.pr)
        write(file, state)
        write(root.resolve("runs/latest.json"), state)
        return state
    }

    private fun write(
        file: Path,
        state: RunState,
    ) {
        Files.createDirectories(file.parent)
        json.writeValue(file.toFile(), state)
    }

    private companion object {
        val RUN_ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    }
}
