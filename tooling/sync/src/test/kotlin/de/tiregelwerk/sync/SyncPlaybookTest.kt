package de.tiregelwerk.sync

import com.fasterxml.jackson.dataformat.yaml.YAMLMapper
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Schritte und Status im Code und im Playbook dürfen nicht auseinanderlaufen. */
class SyncPlaybookTest {
    private val playbook = YAMLMapper().readTree(Path.of("../../playbooks/spec-sync.yaml").toFile())

    private val command = Files.readString(Path.of("../../.claude/commands/spec-sync.md"))

    @Test
    fun `STEPS gleich schritte im Playbook`() {
        assertEquals(RunState.STEPS, playbook["schritte"].map { it["id"].asText() })
    }

    @Test
    fun `STATUSES gleich status werte im Playbook`() {
        assertEquals(RunState.STATUSES, playbook["status"]["werte"].map { it.asText() })
    }

    @Test
    fun `jeder Schritt hat Art, Aufruf, Haltepunkt und verweist auf Vorhandenes`() {
        assertEquals(listOf("neu", "spec", "korrektur"), playbook["modi"].map { it.asText() })
        val claude = Path.of("../../.claude")
        for (step in playbook["schritte"]) {
            val id = step["id"].asText()
            val art = step["art"].asText()
            assertTrue(art in setOf("tool", "skill", "agent"), "$id: art $art")
            assertTrue(step["haltepunkt"]?.asText().orEmpty().isNotBlank(), "$id: haltepunkt fehlt")
            assertTrue(step["zweck"]?.asText().orEmpty().isNotBlank(), "$id: zweck fehlt")
            step["befehl"]?.asText()?.let { cmd ->
                assertTrue(cmd in COMMANDS || cmd.startsWith("./gradlew"), "$id: befehl $cmd ist kein Werkzeug")
            }
            step["agent"]?.asText()?.let { assertTrue(Files.exists(claude.resolve("agents/$it.md")), "$id: Agent $it fehlt") }
            when (art) {
                "tool" -> assertTrue(step["befehl"] != null, "$id: befehl fehlt")
                "skill" -> assertTrue(step["skill"] != null, "$id: skill fehlt")
                "agent" -> assertTrue(step["agent"] != null && step["skill"] != null, "$id: agent und skill fehlen")
            }
        }
    }

    @Test
    fun `der Slash-Command nennt jeden Schritt, Befehl und Agent des Playbooks`() {
        val text = command
        assertTrue(text.startsWith("---\ndescription:"))
        playbook["schritte"].forEach {
            assertTrue(text.contains("`${it["id"].asText()}`"), "Schritt ${it["id"].asText()} fehlt im Command")
        }
        playbook["schritte"].mapNotNull { it["befehl"]?.asText() }.filter { it in COMMANDS }.forEach {
            assertTrue(text.contains("`$it`"), "Befehl $it fehlt im Command")
        }
        playbook["schritte"].mapNotNull { it["agent"]?.asText() }.forEach { assertTrue(text.contains(it), "Agent $it fehlt im Command") }
        // Claude Code setzt den Auftrag für $ARGUMENTS ein; jeder Schritt meldet seinen Status über das Werkzeug run-state.
        assertTrue("\$ARGUMENTS" in text, "\$ARGUMENTS fehlt im Command")
        assertTrue("run-state" in COMMANDS && "run-state --run" in text, "Aufruf von run-state fehlt im Command")
    }

    @Test
    fun `der Slash-Command ruft preflight, agent-input und check im Worktree auf`() {
        listOf("preflight --root", "agent-input --run", "check --run").forEach { assertTrue(it in command, "$it fehlt") }
        CheckStep.entries.forEach { assertTrue("check --step ${it.id}" in command, "${it.id} fehlt") }
        val calls = Regex("""\./gradlew[^`\n]*:tooling:sync:run[^`\n]*""").findAll(command).map { it.value }.toList()
        assertTrue(calls.isNotEmpty(), "kein Aufruf gefunden")
        calls.forEach { assertTrue("-p <Worktree>" in it && "--root <Worktree>" in it, "nicht im Worktree: $it") }
    }

    @Test
    fun `propose ruft vor dem Agenten assign-ids auf`() {
        val propose = playbook["schritte"].first { it["id"].asText() == "propose" }
        assertEquals("assign-ids", propose["befehl"].asText())
    }
}
