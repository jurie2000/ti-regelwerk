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
    fun `der Slash-Command nennt jeden Schritt und jeden Befehl des Playbooks`() {
        val text = Files.readString(Path.of("../../.claude/commands/spec-sync.md"))
        assertTrue(text.startsWith("---\ndescription:"))
        playbook["schritte"].forEach {
            assertTrue(
                text.contains("`${it["id"].asText()}`"),
                "Schritt ${it["id"].asText()} fehlt im Command",
            )
        }
        listOf(
            "--stop-after",
            "run-state",
            "waiting_for_human",
            "\$ARGUMENTS",
            "Haltepunkt",
        ).forEach { assertTrue(text.contains(it), "$it fehlt") }
        playbook["schritte"].mapNotNull { it["befehl"]?.asText() }.filter { it in COMMANDS }.forEach {
            assertTrue(text.contains("`$it`"), "Befehl $it fehlt im Command")
        }
        playbook["schritte"].mapNotNull { it["agent"]?.asText() }.forEach { assertTrue(text.contains(it), "Agent $it fehlt im Command") }
    }

    @Test
    fun `propose ruft vor dem Agenten assign-ids auf, Skill und Command nennen fact-ids yaml`() {
        val propose = playbook["schritte"].first { it["id"].asText() == "propose" }
        assertEquals("assign-ids", propose["befehl"].asText())
        assertTrue("assign-ids" in Files.readString(Path.of("../../.claude/commands/spec-sync.md")))
        assertTrue("fact-ids.yaml" in Files.readString(Path.of("../../.claude/skills/spec-sync-propose/SKILL.md")))
        assertTrue("fact-ids.yaml" in Files.readString(Path.of("../../.claude/agents/bearbeiter.md")))
    }
}
