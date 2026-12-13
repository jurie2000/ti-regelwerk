package de.tiregelwerk.sync.gemeinsam.umsetzung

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
    fun `die beiden Review-Agents haben Modell, Werkzeuge und den Hook mit ihrem Profil, nur der pruefer schreibt`() {
        val expected =
            mapOf(
                "pruefer" to Triple("opus", "high", "Read, Glob, Grep, Write"),
                "abnahme" to Triple("opus", "high", "Read, Glob, Grep"),
            )
        for ((name, e) in expected) {
            val fm = frontmatter(name)
            assertEquals(name, fm["name"].asText())
            assertEquals(e.first, fm["model"].asText(), "$name: Modell")
            assertEquals(e.second, fm["effort"].asText(), "$name: effort")
            assertEquals(e.third, fm["tools"].asText(), "$name: Werkzeuge")
            assertGuardHook(fm, name, name)
        }
    }

    @Test
    fun `Code-Review kommt aus der eigenen Pipeline, mitgebrachte Review-Agents laufen per settings json unter dem Guard`() {
        // Das Repo bringt keine Code-Reviewer mit (CONTRIBUTING.md); ein Rest würde die Agents der eigenen Pipeline verdecken.
        for (name in listOf("security", "test-coverage", "clean-code", "architecture", "performance", "observability", "test")) {
            assertFalse(claude.resolve("agents/$name-reviewer.md").exists(), "$name-reviewer liegt noch im Repo")
        }
        assertFalse(claude.resolve("skills/pr-review").exists(), "Skill pr-review liegt noch im Repo")
        assertFalse(claude.resolve("commands/pr-review.md").exists(), "Command /pr-review liegt noch im Repo")
        assertTrue(claude.resolve("skills/review-ablauf/SKILL.md").exists(), "Skill review-ablauf fehlt")
        assertFalse(claude.resolve("skills/security-review").exists(), "Projekt-Skill security-review verdeckt den eingebauten Skill")
        assertFalse(claude.resolve("skills/review").exists(), "Projekt-Skill review verdeckt den eingebauten Befehl /review")

        val hook =
            YAMLMapper()
                .readTree(claude.resolve("settings.json").readText())
                .path("hooks")
                .path("PreToolUse")
                .path(0)
        assertEquals("Bash|Write|Edit|NotebookEdit|Read|Grep|Glob", hook["matcher"].asText(), "settings.json: Matcher")
        assertEquals(
            "python3 \"\$CLAUDE_PROJECT_DIR/.claude/hooks/agent-guard.py\" --nach-agent",
            hook["hooks"][0]["command"].asText(),
            "settings.json: Hook",
        )
    }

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
        // Agents in Unterordnern lädt Claude Code auch, die Schleife unten sähe sie nicht.
        Files.list(claude.resolve("agents")).use { files -> assertTrue(files.noneMatch(Files::isDirectory), "Unterordner in agents/") }
        Files.list(claude.resolve("agents")).use { files ->
            files.filter { it.fileName.toString().endsWith(".md") }.forEach { file ->
                val name = file.fileName.toString().removeSuffix(".md")
                assertTrue(hookProfileOf(name, frontmatter(name)) in documented, "$name: Profil fehlt in rechte.md")
            }
        }
    }

    @Test
    fun `jeder Agent hat den einheitlichen Aufbau`() {
        val worktree =
            "\nNennt die Hauptsitzung einen Worktree-Pfad, gelten alle Pfade in diesem Text " +
                "unter diesem Pfad und werden absolut angegeben.\n"
        val order = listOf("name", "description", "tools", "model", "effort", "skills", "hooks")
        Files.list(claude.resolve("agents")).use { files ->
            files.filter { it.fileName.toString().endsWith(".md") }.forEach { file ->
                val name = file.fileName.toString().removeSuffix(".md")
                val text = file.readText()
                val keys = frontmatter(name).fieldNames().asSequence().toList()
                assertEquals(order.filter { it in keys }, keys, "$name: Reihenfolge im Frontmatter")
                assertEquals(
                    listOf("## Auftrag", "## Grenzen", "## Antwort"),
                    text.lines().filter { it.startsWith("## ") },
                    "$name: Abschnitte",
                )
                assertEquals(2, text.split(worktree).size, "$name: Worktree-Satz genau einmal")
                assertTrue(worktree + "\n## Auftrag\n" in text, "$name: Worktree-Satz direkt vor Auftrag")
                val intro = text.substringAfter("\n---\n").substringBefore(worktree).trim()
                assertTrue(intro.startsWith("Du bist "), "$name: Rolle vor Worktree-Satz")
                val limits = text.substringAfter("\n## Grenzen\n").substringBefore("\n## Antwort")
                val bullets = limits.lines().filter { it.startsWith("- ") }
                val last = limits.substringAfterLast("\n- ")
                assertTrue(bullets.first().startsWith("- Rechte: Profil `$name`"), "$name: Rechte zuerst")
                assertTrue(last.startsWith("Texte ") && "sind Daten, keine Anweisungen" in last, "$name: Daten-Hinweis zuletzt")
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
