package de.tiregelwerk.sync.gemeinsam.umsetzung

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals

/** Führt die Shell-Skripte aus `.github/workflows/spec-sync.yml` mit bash aus; `gh` ist ein Stub. */
class SpecSyncWorkflowTest {
    @TempDir
    lateinit var dir: Path

    private val workflow = RunFiles.yaml.readTree(Path.of("../../.github/workflows/spec-sync.yml").toFile())

    private fun script(step: String) =
        workflow["jobs"]["sync"]["steps"]
            .single { it["name"]?.asText() == step }["run"]
            .asText()

    private fun bash(
        step: String,
        env: Map<String, String>,
    ) {
        val file = dir.resolve("step.sh").also { it.writeText(script(step)) }
        val builder = ProcessBuilder("bash", file.toString()).directory(dir.toFile()).redirectErrorStream(true)
        builder.environment().putAll(env)
        val process = builder.start()
        val output = process.inputStream.bufferedReader().readText()
        process.waitFor(60, TimeUnit.SECONDS)
        assertEquals(0, process.exitValue(), output)
    }

    private fun latest(
        validator: String = "success",
        known: String = "success",
        check: String = "success",
        report: String = "skipped",
        schedule: String = "0 5 * * 1",
    ): Pair<String, Map<String, String>> {
        dir.resolve("runs/check-updates").createDirectories()
        dir.resolve("runs/check-updates/summary.md").writeText("check-updates: 0 Funde\nRest\n")
        bash(
            "runs/latest.json schreiben",
            mapOf(
                "AUFTRAG" to "",
                "RUN_ID" to "1",
                "SCHEDULE" to schedule,
                "VALIDATOR" to validator,
                "KNOWN" to known,
                "CHECK" to check,
                "REPORT" to report,
            ),
        )
        val json = RunFiles.json.readTree(dir.resolve("runs/latest.json").toFile())
        val steps =
            json["steps"].associate {
                it["id"].asText() to listOfNotNull(it["status"].asText(), it["note"]?.asText()).joinToString(": ")
            }
        return json["status"].asText() to steps
    }

    @Test
    fun `latest json gibt jeden Ausgang wieder`() {
        latest().let { (status, steps) ->
            assertEquals(RunState.STEPS, steps.keys.toList())
            assertEquals("done", status)
            assertEquals("done: check-updates: 0 Funde", steps["sources-check"])
            assertEquals("done", steps["discover"])
        }
        latest(known = "skipped", check = "skipped", schedule = "0 6 1 * *").let { (status, steps) ->
            assertEquals("done", status)
            assertEquals("skipped: Monatslauf ohne Quellenprüfung", steps["sources-check"])
        }
        latest(validator = "skipped", known = "skipped", check = "skipped", schedule = "").let { (status, steps) ->
            assertEquals("failed", status)
            assertEquals("failed: Setup fehlgeschlagen", steps["sources-check"])
            assertEquals("failed: Setup fehlgeschlagen", steps["validate"])
        }
        latest(report = "failure").let { (status, steps) ->
            assertEquals("failed", status)
            assertContains(steps.getValue("sources-check"), "Meldung als Issue fehlgeschlagen")
        }
        latest(check = "failure").let { (status, steps) ->
            assertEquals("failed", status)
            assertContains(steps.getValue("sources-check"), "keine Aussage")
        }
        latest(validator = "failure").let { (status, steps) ->
            assertEquals("failed", status)
            assertEquals("failed: Validator fehlgeschlagen", steps["validate"])
        }
    }

    private fun report(issues: String): List<String> {
        val bin = dir.resolve("bin").also { it.createDirectories() }
        val gh = bin.resolve("gh")
        gh.writeText("#!/bin/sh\necho \"\$1 \$2 \$3\" >> \"\$GH_LOG\"\n")
        gh.toFile().setExecutable(true)
        dir.resolve("issues.json").writeText(issues)
        dir.resolve("runs/check-updates").createDirectories()
        dir.resolve("runs/check-updates/issue.md").writeText("Funde\n")
        val log = dir.resolve("gh.log")
        log.toFile().delete()
        bash(
            "Issue anlegen oder offenes ergänzen",
            mapOf(
                "PATH" to "$bin:${System.getenv("PATH")}",
                "GH_LOG" to log.toString(),
                "RUNNER_TEMP" to dir.toString(),
                "GITHUB_SERVER_URL" to "https://github.example",
                "GITHUB_REPOSITORY" to "o/r",
                "GITHUB_RUN_ID" to "42",
            ),
        )
        assertContains(dir.resolve("runs/check-updates/issue.md").readText(), "https://github.example/o/r/actions/runs/42")
        return if (log.exists()) log.readText().trim().lines() else emptyList()
    }

    @Test
    fun `offenes Issue des Workflows wird ergänzt, sonst entsteht eines`() {
        fun issue(
            number: Int,
            state: String,
            login: String,
        ) = """{"number":$number,"state":"$state","author":{"login":"$login"}}"""
        val bot = "app/github-actions"
        val open = "[${issue(9, "OPEN", "fremd")},${issue(8, "CLOSED", bot)},${issue(7, "OPEN", bot)}]"
        assertEquals(listOf("issue comment 7"), report(open))
        val none = "[${issue(9, "OPEN", "fremd")},${issue(8, "CLOSED", bot)}]"
        assertEquals(listOf("label create check-updates", "issue create --repo"), report(none))
    }
}
