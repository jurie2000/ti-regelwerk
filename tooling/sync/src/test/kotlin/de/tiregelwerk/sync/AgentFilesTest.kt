package de.tiregelwerk.sync

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** R-004: Frontmatter, Skills und Profile der Agent-Dateien in `.claude/agents/`, gekoppelt an den Hook und `rechte.md`. */
class AgentFilesTest {
    private val claude = Path.of("../../.claude").toAbsolutePath().normalize()
    private val guard = claude.resolve("hooks/agent-guard.py")

    @Test
    fun `die drei Review-Agents haben Modell, nur lesende Werkzeuge und den Hook mit ihrem Profil`() {
        val expected = mapOf("pruefer" to ("opus" to "high"), "nachpruefer" to ("sonnet" to "medium"), "abnahme" to ("opus" to "high"))
        for ((name, e) in expected) {
            val fm = frontmatter(name)
            assertEquals(name, fm["name"].asText())
            assertEquals(e.first, fm["model"].asText(), "$name: Modell")
            assertEquals(e.second, fm["effort"].asText(), "$name: effort")
            assertEquals("Read, Glob, Grep", fm["tools"].asText(), "$name: Werkzeuge")
            assertGuardHook(fm, name, name)
        }
    }

    @Test
    fun `die sechs Fach-Agents haben Modell, Skill, nur lesende Werkzeuge und den Hook mit Profil reviewer`() {
        // Security entscheidet über Blocker und bekommt Opus; die regelbasierten Sichten laufen auf Sonnet (Konzept 002, Frage 4).
        val agents =
            mapOf(
                "security-reviewer" to Erwartet("appsec-review", "opus", "high"),
                "test-coverage-reviewer" to Erwartet("test-coverage-review", "sonnet", "medium"),
                "clean-code-reviewer" to Erwartet("clean-code-review", "sonnet", "medium"),
                "architecture-reviewer" to Erwartet("architecture-review", "sonnet", "medium"),
                "performance-reviewer" to Erwartet("performance-review", "sonnet", "medium"),
                "observability-reviewer" to Erwartet("observability-review", "sonnet", "medium"),
            )
        for ((name, erwartet) in agents) {
            val fm = frontmatter(name)
            assertEquals(name, fm["name"].asText())
            assertEquals(erwartet.model, fm["model"].asText(), "$name: Modell")
            assertEquals(erwartet.effort, fm["effort"].asText(), "$name: effort")
            assertEquals("Read, Grep, Glob, Bash", fm["tools"].asText(), "$name: Werkzeuge")
            assertEquals(listOf(erwartet.skill), fm["skills"].map { it.asText() }, "$name: Skill")
            assertTrue(claude.resolve("skills/${erwartet.skill}/SKILL.md").exists(), "$name: Skill ${erwartet.skill} fehlt")
            assertGuardHook(fm, "reviewer", name)
        }
        assertTrue(claude.resolve("skills/pr-review/SKILL.md").exists(), "Skill pr-review fehlt")
        assertTrue(claude.resolve("commands/pr-review.md").exists(), "Command /pr-review fehlt")
        assertTrue(claude.resolve("skills/review-ablauf/SKILL.md").exists(), "Skill review-ablauf fehlt")
        assertFalse(claude.resolve("skills/security-review").exists(), "Projekt-Skill security-review verdeckt den eingebauten Skill")
        assertFalse(claude.resolve("skills/review").exists(), "Projekt-Skill review verdeckt den eingebauten Befehl /review")
    }

    private data class Erwartet(
        val skill: String,
        val model: String,
        val effort: String,
    )

    private fun assertGuardHook(
        fm: JsonNode,
        profile: String,
        agent: String,
    ) {
        assertEquals(profile, hookProfileOf(agent, fm), "$agent: Profil")
        val hook = guardHook(fm)
        assertEquals("Bash|Write|Edit|NotebookEdit|Read|Grep|Glob", hook["matcher"].asText(), "$agent: Matcher")
        assertEquals(
            "python3 \"\$CLAUDE_PROJECT_DIR/.claude/hooks/agent-guard.py\" $profile",
            hook["hooks"][0]["command"].asText(),
            "$agent: Hook",
        )
    }

    private fun frontmatter(name: String): JsonNode {
        val text = claude.resolve("agents/$name.md").readText()
        assertTrue(text.startsWith("---\n"), "$name: Frontmatter fehlt")
        return YAMLMapper().readTree(text.removePrefix("---\n").substringBefore("\n---\n"))
    }

    @Test
    fun `rechte md nennt genau die Profile des Hooks`() =
        assertEquals(hookProfiles(), documentedProfiles(), "Profile in rechte.md und im Hook")

    @Test
    fun `jeder Agent nutzt ein Profil aus rechte md`() {
        val documented = documentedProfiles()
        Files.list(claude.resolve("agents")).use { files ->
            files.filter { it.fileName.toString().endsWith(".md") }.forEach { file ->
                val name = file.fileName.toString().removeSuffix(".md")
                assertTrue(hookProfileOf(name, frontmatter(name)) in documented, "$name: Profil fehlt in rechte.md")
            }
        }
    }

    /** Der Hook nennt seine Profile in der Meldung, wenn er ohne Profil aufgerufen wird. */
    private fun hookProfiles(): Set<String> {
        assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor() == 0 }.getOrDefault(false), "python3 fehlt")
        val p = ProcessBuilder("python3", guard.toString()).start()
        p.outputStream.close()
        assertTrue(p.waitFor(20, TimeUnit.SECONDS))
        val message = p.errorStream.readAllBytes().decodeToString()
        val profiles =
            message
                .substringAfter("(")
                .substringBefore(")")
                .split(", ")
                .toSet()
        assertTrue("reviewer" in profiles, "Profile aus dem Hook nicht lesbar: $message")
        return profiles
    }

    private fun documentedProfiles(): Set<String> =
        claude
            .resolve("rechte.md")
            .readText()
            .lines()
            .mapNotNull { Regex("^\\| `([a-z]+)` \\|").find(it)?.groupValues?.get(1) }
            .toSet()

    private fun hookProfileOf(
        agent: String,
        fm: JsonNode,
    ): String {
        val command =
            guardHook(fm)
                .path("hooks")
                .path(0)
                .path("command")
                .asText()
        assertTrue("agent-guard.py" in command, "$agent: Hook agent-guard.py fehlt im Frontmatter")
        return command.substringAfterLast(" ")
    }

    private fun guardHook(fm: JsonNode): JsonNode = fm.path("hooks").path("PreToolUse").path(0)

    @Test
    fun `die Agents des Pflege-Laufs haben Modell, Werkzeuge, Skill und den Hook mit ihrem Profil`() {
        val expected =
            mapOf(
                "extractor" to Triple("sonnet", "Read, Glob, Grep, Edit, Write", "spec-sync-extract"),
                "gegenpruefer" to Triple("opus", "Read, Grep, Edit, Write", "spec-sync-verify"),
                "lueckenpruefer" to Triple("sonnet", "Read, Grep, Edit, Write", "spec-sync-luecken"),
                "bearbeiter" to Triple("opus", "Read, Glob, Grep, Edit, Write, Bash", "spec-sync-propose"),
            )
        for ((name, e) in expected) {
            val fm = frontmatter(name)
            assertEquals(name, fm["name"].asText())
            assertEquals(e.first, fm["model"].asText(), "$name: Modell")
            assertEquals(e.second, fm["tools"].asText(), "$name: Werkzeuge")
            assertEquals(listOf(e.third), fm["skills"].map { it.asText() })
            assertTrue(claude.resolve("skills/${e.third}/SKILL.md").exists())
            assertGuardHook(fm, name, name)
        }
        assertEquals("medium", frontmatter("extractor")["effort"].asText())
        assertEquals("high", frontmatter("gegenpruefer")["effort"].asText())
        assertEquals("medium", frontmatter("lueckenpruefer")["effort"].asText())
        assertTrue(guard.exists())
    }
}
