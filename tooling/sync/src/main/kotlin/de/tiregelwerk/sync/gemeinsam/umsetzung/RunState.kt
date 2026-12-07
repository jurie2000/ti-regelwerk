package de.tiregelwerk.sync.gemeinsam.umsetzung

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import kotlin.io.path.exists

/** Ein Schritt im Lauf: `id` aus [RunState.STEPS], `status` aus [RunState.STEP_STATUSES]. */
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
        /**
         * Schritte in Reihenfolge, nach dem Pflege-Ablauf und danach der Review-Ablauf (Skill
         * `review-ablauf`); gleich `schritte` im Playbook.
         */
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
                "review",
                "fix",
                "abnahme",
            )

        /** Gleich `status.schritt` im Playbook. */
        val STEP_STATUSES = listOf("pending", "running", "done", "failed", "waiting_for_human", "skipped")

        /** Ergebnisse von [overall], gleich `status.gesamt` im Playbook. */
        val OVERALL_STATUSES = STEP_STATUSES - setOf("pending", "skipped")

        fun new(
            runId: String,
            auftrag: String,
            now: Instant,
        ) = RunState(runId, now.toString(), auftrag, STEPS.map { StepState(it, "pending") }, "running")

        /**
         * Gesamtstatus aus den Schritten: `failed` vor `waiting_for_human` vor `running`.
         * noch ein Schritt `pending` = `running`;
         * sonst `done` (auch lauter `skipped`: Abbruch ohne Ergebnis, Abschnitt 4.3).
         */
        fun overall(steps: List<StepState>): String {
            val s = steps.map { it.status }.toSet()
            return when {
                "failed" in s -> "failed"
                "waiting_for_human" in s -> "waiting_for_human"
                "running" in s -> "running"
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

    /**
     * Setzt [step] auf [status]; legt den Lauf beim ersten Aufruf an. Eine Notiz lässt sich überschreiben, nicht löschen.
     * `runs/latest.json` zeigt immer den zuletzt gemeldeten Lauf. [auftrag] zählt nur beim Anlegen; ein abweichender
     * nicht leerer Wert bei einem bestehenden Lauf ist ein Fehler. Mit [skipRest] werden alle späteren `pending`-Schritte
     * `skipped` (Lauf endet hier). Ungültige Eingaben (`IllegalArgumentException`)
     * schreiben nichts.
     */
    fun update(
        runId: String,
        step: String,
        status: String,
        note: String? = null,
        pr: String? = null,
        auftrag: String = "",
        skipRest: Boolean = false,
    ): RunState {
        require(RUN_ID.matches(runId) && runId !in RESERVED) { "Ungültige Lauf-ID: $runId" }
        require(step in RunState.STEPS) { "Unbekannter Schritt: $step (erlaubt: ${RunState.STEPS.joinToString()})" }
        require(status in RunState.STEP_STATUSES) {
            "Unbekannter Status: $status (erlaubt: ${RunState.STEP_STATUSES.joinToString()})"
        }
        require(!skipRest || status == "done") { "--rest skipped nur mit --status done" }
        require(note == null || TEXT.matches(note)) { "Ungültige Notiz (höchstens 500 Zeichen, keine Steuerzeichen)" }
        requireValidAuftrag(auftrag)
        require(pr == null || PR_URL.matches(pr)) { "Ungültige PR-URL (erwartet: https://github.com/<owner>/<repo>/pull/<nr>)" }
        val file = root.resolve("runs/$runId/state.json")
        val old = if (file.exists()) reading(file) { json.readValue<RunState>(file.toFile()) } else RunState.new(runId, auftrag, clock())
        require(old.steps.any { it.id == step }) { "Schritt $step fehlt in ${root.relativize(file)}" }
        require(auftrag.isEmpty() || auftrag == old.auftrag) { "Auftrag weicht von dem des bestehenden Laufs ab" }
        val steps = updated(old.steps, step, status, note, skipRest)
        val state = old.copy(steps = steps, status = RunState.overall(steps), pr = pr ?: old.pr)
        write(file, state)
        write(root.resolve("runs/latest.json"), state)
        return state
    }

    private fun updated(
        steps: List<StepState>,
        step: String,
        status: String,
        note: String?,
        skipRest: Boolean,
    ): List<StepState> {
        val index = steps.indexOfFirst { it.id == step }
        return steps.mapIndexed { i, it ->
            when {
                i == index -> StepState(step, status, note ?: it.note)
                skipRest && i > index && it.status == "pending" -> it.copy(status = "skipped")
                else -> it
            }
        }
    }

    /** Schreibt über eine Temp-Datei im selben Ordner, damit Leser nie eine halbe Datei sehen. */
    private fun write(
        file: Path,
        state: RunState,
    ) {
        Files.createDirectories(file.parent)
        val tmp = Files.createTempFile(file.parent, file.fileName.toString(), ".tmp")
        try {
            json.writeValue(tmp.toFile(), state)
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    companion object {
        /** Auch vor dem Anlegen eines Worktrees (`prepare`). */
        fun requireValidAuftrag(auftrag: String) =
            require(auftrag.isEmpty() || TEXT.matches(auftrag)) {
                "Ungültiger Auftrag (höchstens 500 Zeichen, keine Steuerzeichen)"
            }

        private val RUN_ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
        private val RESERVED = setOf("latest", "latest.json")
        private val TEXT = Regex("[^\\p{Cntrl}]{0,500}")
        private val PR_URL = Regex("https://github\\.com/[\\w.-]+/[\\w.-]+/pull/\\d+")
    }
}
