package de.tiregelwerk.sync

import com.fasterxml.jackson.dataformat.yaml.YAMLMapper
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Schritte und Status im Code und im Playbook dürfen nicht auseinanderlaufen. */
class SyncPlaybookTest {
    private val playbookText = Files.readString(Path.of("../../playbooks/spec-sync.yaml"))

    private val playbook = YAMLMapper().readTree(playbookText)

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
            assertTrue(step["ablauf"]?.asText().orEmpty().isNotBlank(), "$id: ablauf fehlt")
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
    fun `der Ablauf jedes Schritts nennt seinen Befehl und Agent`() {
        for (step in playbook["schritte"]) {
            val id = step["id"].asText()
            val ablauf = step["ablauf"].asText()
            step["befehl"]?.asText()?.let { assertTrue("`$it" in ablauf, "$id: Befehl $it fehlt im Ablauf") }
            step["agent"]?.asText()?.let { assertTrue("`$it`" in ablauf, "$id: Agent $it fehlt im Ablauf") }
        }
    }

    @Test
    fun `das Playbook beschreibt den ganzen Lauf`() {
        listOf("aufruf", "vorbereitung", "regeln", "klaerungsrunde", "abbruch", "worktree_entfernen", "bericht").forEach {
            val block = playbook[it]
            assertTrue(block != null && (block.asText().isNotBlank() || !block.isEmpty), "Block $it fehlt")
        }
    }

    @Test
    fun `das Playbook ruft run-state, preflight, agent-input und check im Worktree auf`() {
        listOf("run-state --run", "preflight --root", "agent-input --run", "check --run").forEach {
            assertTrue(it in playbookText, "$it fehlt")
        }
        CheckStep.entries.forEach { assertTrue("check --step ${it.id}" in playbookText, "${it.id} fehlt") }
        val calls = Regex("""\./gradlew[^`\n]*:tooling:sync:run[^`\n]*""").findAll(playbookText).map { it.value }.toList()
        assertTrue(calls.isNotEmpty(), "kein Aufruf gefunden")
        calls.forEach { assertTrue("-p <Worktree>" in it && "--root <Worktree>" in it, "nicht im Worktree: $it") }
    }

    @Test
    fun `der Slash-Command startet nur das Playbook`() {
        assertTrue(command.startsWith("---\ndescription:"))
        // Claude Code setzt den Auftrag für $ARGUMENTS ein.
        assertTrue("\$ARGUMENTS" in command, "\$ARGUMENTS fehlt im Command")
        assertTrue("playbooks/spec-sync.yaml" in command, "Playbook fehlt im Command")
        // Die Grenze hält den Command davon ab, wieder eine zweite Ablaufbeschreibung zu werden.
        assertTrue(command.lines().size <= 30, "Command zu lang: ${command.lines().size} Zeilen")
        assertTrue("| Schritt |" !in command, "Schritt-Tabelle gehört ins Playbook")
    }

    @Test
    fun `propose ruft vor dem Agenten assign-ids auf`() {
        val propose = playbook["schritte"].first { it["id"].asText() == "propose" }
        assertEquals("assign-ids", propose["befehl"].asText())
    }
}
