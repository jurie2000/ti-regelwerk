package de.tiregelwerk.sync

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** P-007 und R-004: Hook `agent-guard.py` (blockt git push, curl, gh, Pfade außerhalb der Rolle) und die Agent-Dateien. */
class AgentsTest {
    @TempDir
    lateinit var tmp: Path

    private val claude = Path.of("../../.claude").toAbsolutePath().normalize()
    private val guard = claude.resolve("hooks/agent-guard.py")
    private lateinit var root: Path
    private val json = ObjectMapper()

    @BeforeEach
    fun setup() {
        assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor() == 0 }.getOrDefault(false), "python3 fehlt")
        root = tmp.resolve("projekt").createDirectories()
        listOf("runs/r1/text/gemSpec_KT", "data/facts", "archive/2020", ".git", "schema").forEach { root.resolve(it).createDirectories() }
        root.resolve("runs/r1/text/gemSpec_KT/1.1.txt").writeText("Text\n")
        Files.createSymbolicLink(root.resolve("data/aussen"), tmp.resolve("aussen").createDirectories())
    }

    private fun run(
        profile: String,
        tool: String,
        input: Map<String, Any?>,
    ): Pair<Int, String> {
        val p =
            ProcessBuilder("python3", guard.toString(), profile)
                .also { it.environment()["CLAUDE_PROJECT_DIR"] = root.toString() }
                .start()
        p.outputStream.use { it.write(json.writeValueAsBytes(mapOf("tool_name" to tool, "tool_input" to input, "cwd" to root.toString()))) }
        assertTrue(p.waitFor(20, TimeUnit.SECONDS))
        return p.exitValue() to p.errorStream.readAllBytes().decodeToString()
    }

    private fun allowed(
        profile: String,
        tool: String,
        input: Map<String, Any?>,
    ) = assertEquals(0, run(profile, tool, input).first, "$profile $tool $input sollte erlaubt sein")

    private fun blocked(
        profile: String,
        tool: String,
        input: Map<String, Any?>,
    ) = assertEquals(2, run(profile, tool, input).first, "$profile $tool $input sollte blockiert sein")

    private fun bash(cmd: String) = mapOf("command" to cmd)

    private fun file(path: String) = mapOf("file_path" to path)

    @Test
    fun `bearbeiter darf nur einzelne gradlew-Aufrufe`() {
        allowed("bearbeiter", "Bash", bash("./gradlew check"))
        allowed("bearbeiter", "Bash", bash("./gradlew :tooling:validate:run"))
        allowed("bearbeiter", "Bash", bash("  ./gradlew check --console=plain  "))
    }

    @Test
    fun `git push, curl, gh und Verkettungen werden blockiert`() {
        listOf(
            "git push",
            "git push origin main",
            "git push --force",
            "curl https://example.org",
            "wget https://example.org",
            "gh pr create",
            "gh --version",
            "ssh host",
            "git status",
            "ls",
            "./gradlew check && curl x",
            "./gradlew check; git push",
            "./gradlew check | tee x",
            "./gradlew check > out",
            "./gradlew \$(curl x)",
            "./gradlew `curl x`",
            "./gradlew check\ncurl x",
            "cd / && ./gradlew check",
            "sudo ./gradlew check",
            "bash -c './gradlew check'",
            "./gradlewx check",
            "x=1 ./gradlew check",
            "",
        ).forEach { blocked("bearbeiter", "Bash", bash(it)) }
    }

    @Test
    fun `extractor und gegenpruefer haben kein Bash, auch nicht gradlew`() {
        listOf("extractor", "gegenpruefer").forEach {
            blocked(it, "Bash", bash("./gradlew check"))
            blocked(it, "Bash", bash("git push"))
        }
        val (_, message) = run("extractor", "Bash", bash("curl x"))
        assertTrue(message.startsWith("agent-guard:"))
    }

    @Test
    fun `extractor schreibt nur candidates yaml und coverage yaml und liest nicht in git oder archive`() {
        allowed("extractor", "Write", file("runs/r1/candidates.yaml"))
        allowed("extractor", "Write", file("$root/runs/r1/candidates.yaml"))
        allowed("extractor", "Write", file("runs/r1/coverage.yaml"))
        allowed("extractor", "Edit", file("$root/runs/r1/coverage.yaml"))
        listOf(
            "runs/r1/coverage-result.yaml",
            "runs/r1/coverage.yaml.bak",
            "runs/r1/text/gemSpec_KT/requirements.yaml",
            "runs/../coverage.yaml",
            "coverage.yaml",
        ).forEach { blocked("extractor", "Write", file(it)) }
        allowed("extractor", "Read", file("runs/r1/text/gemSpec_KT/1.1.txt"))
        listOf(
            "runs/r1/verified.yaml",
            "data/facts/x.yaml",
            "runs/r1/text/a.txt",
            "runs/../candidates.yaml",
            "/etc/passwd",
            "candidates.yaml",
        ).forEach {
            blocked("extractor", "Write", file(it))
        }
        blocked("extractor", "Edit", file("data/facts/x.yaml"))
        allowed("extractor", "Read", file("runs/r1/text/gemSpec_KT/1.1.txt"))
        allowed("extractor", "Grep", mapOf("path" to "runs/r1/text", "pattern" to "x"))
        listOf("archive/2020/x.yaml", ".git/config", "../etc", "/etc/passwd").forEach { blocked("extractor", "Read", file(it)) }
        blocked("extractor", "Grep", mapOf("pattern" to "x"))
        blocked("extractor", "Glob", mapOf("pattern" to "**/*"))
    }

    @Test
    fun `gegenpruefer liest nur text und schreibt nur verified yaml`() {
        allowed("gegenpruefer", "Read", file("runs/r1/text/gemSpec_KT/1.1.txt"))
        allowed("gegenpruefer", "Grep", mapOf("path" to "runs/r1/text", "pattern" to "x"))
        allowed("gegenpruefer", "Write", file("runs/r1/verified.yaml"))
        blocked("gegenpruefer", "Write", file("runs/r1/coverage.yaml"))
        blocked("bearbeiter", "Write", file("runs/r1/coverage.yaml"))
        listOf(
            "runs/r1/candidates.yaml",
            "runs/r1/located.yaml",
            "data/meta.yaml",
            "CLAUDE.md",
            "runs/r1/text/../candidates.yaml",
        ).forEach {
            blocked("gegenpruefer", "Read", file(it))
        }
        blocked("gegenpruefer", "Grep", mapOf("pattern" to "x"))
        blocked("gegenpruefer", "Grep", mapOf("path" to "runs", "pattern" to "x"))
        listOf("runs/r1/candidates.yaml", "data/x.yaml", "runs/r1/text/x.txt").forEach { blocked("gegenpruefer", "Write", file(it)) }
    }

    @Test
    fun `bearbeiter schreibt nur data und proposal md, auch nicht über Symlinks oder ungültige Lauf-IDs`() {
        allowed("bearbeiter", "Write", file("data/facts/gemSpec_KT.yaml"))
        allowed("bearbeiter", "Edit", file("data/model/components/kt.yaml"))
        allowed("bearbeiter", "Write", file("runs/r1/proposal.md"))
        listOf(
            "README.md",
            "CLAUDE.md",
            "archive/2020/x.yaml",
            "playbooks/spec-sync.yaml",
            "runs/r1/verified.yaml",
            ".claude/hooks/agent-guard.py",
            "data/aussen/x.yaml",
            "data/../README.md",
            "runs/../proposal.md",
            "runs/.x/proposal.md",
            "data",
            "/tmp/x",
        ).forEach { blocked("bearbeiter", "Write", file(it)) }
        allowed("bearbeiter", "Read", file("data/meta.yaml"))
        allowed("bearbeiter", "Grep", mapOf("path" to "data", "pattern" to "F-KT"))
        listOf("archive/2020/x.yaml", ".git/config", "data/aussen/x").forEach { blocked("bearbeiter", "Read", file(it)) }
    }

    @Test
    fun `bearbeiter darf lesend suchen, aber nur im Lesebereich und ohne Umwege`() {
        listOf(
            "grep -rn \"TIP1-A_3006\" runs/r1/text",
            "grep -rniF \"Werksreset\" runs/r1/text/gemSpec_KT",
            "grep -rn -C3 \"x\" data",
            "grep -n x data/facts/gemSpec_KT.yaml",
            "grep -rn --include=*.txt x runs/r1/text",
            "ls schema",
            "ls -la data",
            "find schema",
            "find schema -name \"*.json\"",
            "find runs/r1/text -type f -name \"*.txt\" -maxdepth 2",
        ).forEach { allowed("bearbeiter", "Bash", bash(it)) }
        listOf(
            "grep -rn x .",
            "grep -rn x $root",
            "grep -rn x ..",
            "grep -rn x /etc",
            "grep -rn x archive",
            "grep -rn x archive/2020",
            "grep -rn x .git",
            "grep -R x data",
            "grep -rn x",
            "grep x",
            "grep -f muster data",
            "grep -rn x data/*",
            "grep -rn x data/aussen",
            "grep -rn --exec x data",
            "grep -rn -e x data",
            "ls",
            "ls ..",
            "ls -R .",
            "ls /",
            "ls archive",
            "ls data/*",
            "find . -name x",
            "find schema -delete",
            "find schema -name x -exec rm x",
            "find schema -name",
            "find .git -name x",
            "find schema -type l",
            "find schema -maxdepth 12",
            "cat data/meta.yaml",
            "head data/meta.yaml",
            "sed -n 1p data/meta.yaml",
            "rm -rf data",
            "mkdir data/x",
            "cp data/a data/b",
            "python3 -c 1",
            "grep -rn x data | head",
            "grep -rn x data > out",
            "grep -rn x data; ls",
            "grep -rn \$(x) data",
            "grep -rn x data && ls schema",
        ).forEach { blocked("bearbeiter", "Bash", bash(it)) }
        listOf("extractor", "gegenpruefer").forEach {
            blocked(it, "Bash", bash("grep -rn x runs/r1/text"))
            blocked(it, "Bash", bash("ls schema"))
        }
    }

    @Test
    fun `unbekanntes Profil, kaputte Eingabe und fremde Werkzeuge blockieren`() {
        blocked("niemand", "Read", file("data/x"))
        blocked("bearbeiter", "WebFetch", mapOf("url" to "https://x"))
        blocked("bearbeiter", "Agent", mapOf("prompt" to "x"))
        val p = ProcessBuilder("python3", guard.toString(), "bearbeiter").start()
        p.outputStream.use { it.write("kein json".toByteArray()) }
        p.waitFor(20, TimeUnit.SECONDS)
        assertEquals(2, p.exitValue())
        val q = ProcessBuilder("python3", guard.toString()).start()
        q.outputStream.close()
        q.waitFor(20, TimeUnit.SECONDS)
        assertEquals(2, q.exitValue())
    }

    private val readOnly = listOf("pruefer", "nachpruefer", "abnahme")

    @Test
    fun `pruefer, nachpruefer und abnahme schreiben nichts und haben kein Bash`() {
        for (name in readOnly) {
            listOf(
                "data/facts/gemSpec_KT.yaml",
                "data/model/components/kt.yaml",
                "review/31.yaml",
                "rules/daten.md",
                "runs/r1/proposal.md",
                "CLAUDE.md",
                "README.md",
                "data/aussen/x.yaml",
                "/tmp/x",
            ).forEach { path ->
                blocked(name, "Write", file(path))
                blocked(name, "Edit", file(path))
            }
            blocked(name, "NotebookEdit", mapOf("notebook_path" to "data/x.ipynb"))
            listOf("./gradlew check", "grep -rn KT data", "ls data", "git diff", "git push", "curl https://x").forEach {
                blocked(name, "Bash", bash(it))
            }
        }
    }

    @Test
    fun `pruefer, nachpruefer und abnahme lesen im Projekt, aber nicht in git oder archive`() {
        for (name in readOnly) {
            listOf("data/facts", "CLAUDE.md", "rules/daten.md", "runs/r1/text/gemSpec_KT/1.1.txt").forEach {
                allowed(name, "Read", file(it))
            }
            allowed(name, "Grep", mapOf("pattern" to "KT", "path" to "data"))
            allowed(name, "Glob", mapOf("pattern" to "*.yaml", "path" to "data/facts"))
            listOf(".git/config", "archive/2020/x.yaml", "data/aussen/x.yaml", "../x").forEach { blocked(name, "Read", file(it)) }
            blocked(name, "Grep", mapOf("pattern" to "KT"))
            blocked(name, "Glob", mapOf("pattern" to "**/*.yaml"))
            blocked(name, "WebFetch", mapOf("url" to "https://x"))
        }
    }

    @Test
    fun `die drei Review-Agents haben Modell, nur lesende Werkzeuge und den Hook mit ihrem Profil`() {
        val expected = mapOf("pruefer" to ("opus" to "high"), "nachpruefer" to ("sonnet" to "medium"), "abnahme" to ("opus" to "high"))
        for ((name, e) in expected) {
            val fm = frontmatter(name)
            assertEquals(name, fm["name"].asText())
            assertEquals(e.first, fm["model"].asText(), "$name: Modell")
            assertEquals(e.second, fm["effort"].asText(), "$name: effort")
            assertEquals("Read, Glob, Grep", fm["tools"].asText(), "$name: Werkzeuge")
            val hook = fm["hooks"]["PreToolUse"][0]
            assertEquals("Bash|Write|Edit|NotebookEdit|Read|Grep|Glob", hook["matcher"].asText())
            assertEquals(
                "python3 \"\$CLAUDE_PROJECT_DIR/.claude/hooks/agent-guard.py\" $name",
                hook["hooks"][0]["command"].asText(),
            )
        }
    }

    @Test
    fun `reviewer darf gradlew, Suche und lesendes git, aber nichts schreiben`() {
        listOf(
            "./gradlew test koverXmlReport",
            "grep -rn KT data",
            "git diff main...HEAD",
            "git diff --stat main...HEAD",
            "git diff --name-status main...HEAD",
            "git log -p -S 'muster'",
            "git merge-base main HEAD",
            "git show HEAD:CLAUDE.md",
            "git blame CLAUDE.md",
        ).forEach { allowed("reviewer", "Bash", bash(it)) }
        listOf(
            "git push",
            "git commit -m x",
            "git checkout main",
            "git -C /tmp diff",
            "git -c core.pager=x diff",
            "git diff --output=x.txt",
            "git diff -o x.txt",
            "git diff --ext-diff",
            "git log --textconv",
            "git",
            "git diff | tee x",
            "curl https://x",
            "npm audit",
            "osv-scanner -r data",
        ).forEach { blocked("reviewer", "Bash", bash(it)) }
        listOf("data/facts/x.yaml", "CLAUDE.md", "tooling/x.kt", ".claude/agents/x.md").forEach {
            blocked("reviewer", "Write", file(it))
            blocked("reviewer", "Edit", file(it))
        }
        allowed("reviewer", "Read", file("CLAUDE.md"))
        blocked("reviewer", "Read", file(".git/config"))
        blocked("reviewer", "Read", file("archive/2020/x.yaml"))
    }

    @Test
    fun `andere Profile bekommen kein git`() {
        blocked("bearbeiter", "Bash", bash("git diff"))
        blocked("pruefer", "Bash", bash("git diff"))
    }

    @Test
    fun `die sechs Fach-Agents haben Skill und den Hook mit Profil reviewer`() {
        val agents =
            mapOf(
                "security-reviewer" to "appsec-review",
                "test-coverage-reviewer" to "test-coverage-review",
                "clean-code-reviewer" to "clean-code-review",
                "architecture-reviewer" to "architecture-review",
                "performance-reviewer" to "performance-review",
                "observability-reviewer" to "observability-review",
            )
        for ((name, skill) in agents) {
            val fm = frontmatter(name)
            assertEquals(name, fm["name"].asText())
            assertEquals(skill, fm["skills"].asText(), "$name: Skill")
            assertTrue(claude.resolve("skills/$skill/SKILL.md").exists(), "$name: Skill fehlt")
            val hook = fm["hooks"]["PreToolUse"][0]
            assertEquals("Bash|Write|Edit|NotebookEdit|Read|Grep|Glob", hook["matcher"].asText())
            assertEquals(
                "python3 \"\$CLAUDE_PROJECT_DIR/.claude/hooks/agent-guard.py\" reviewer",
                hook["hooks"][0]["command"].asText(),
            )
        }
        assertTrue(claude.resolve("skills/pr-review/SKILL.md").exists())
        assertTrue(claude.resolve("commands/pr-review.md").exists())
        // Kein Projekt-Skill darf wie der eingebaute Skill security-review heißen.
        assertTrue(!claude.resolve("skills/security-review").exists())
    }

    private fun frontmatter(name: String): com.fasterxml.jackson.databind.JsonNode {
        val text = claude.resolve("agents/$name.md").readText()
        assertTrue(text.startsWith("---\n"), "$name: Frontmatter fehlt")
        return YAMLMapper().readTree(text.removePrefix("---\n").substringBefore("\n---\n"))
    }

    @Test
    fun `die drei Agents haben Modell, Werkzeuge, Skill und den Hook mit ihrem Profil`() {
        val expected =
            mapOf(
                "extractor" to Triple("sonnet", "Read, Glob, Grep, Write", "spec-sync-extract"),
                "gegenpruefer" to Triple("opus", "Read, Grep, Write", "spec-sync-verify"),
                "bearbeiter" to Triple("opus", "Read, Glob, Grep, Edit, Write, Bash", "spec-sync-propose"),
            )
        for ((name, e) in expected) {
            val fm = frontmatter(name)
            assertEquals(name, fm["name"].asText())
            assertEquals(e.first, fm["model"].asText(), "$name: Modell")
            assertEquals(e.second, fm["tools"].asText(), "$name: Werkzeuge")
            assertEquals(listOf(e.third), fm["skills"].map { it.asText() })
            assertTrue(claude.resolve("skills/${e.third}/SKILL.md").exists())
            val hook = fm["hooks"]["PreToolUse"][0]
            assertEquals("Bash|Write|Edit|NotebookEdit|Read|Grep|Glob", hook["matcher"].asText())
            assertEquals(
                "python3 \"\$CLAUDE_PROJECT_DIR/.claude/hooks/agent-guard.py\" $name",
                hook["hooks"][0]["command"].asText(),
            )
        }
        assertEquals("medium", frontmatter("extractor")["effort"].asText())
        assertEquals("high", frontmatter("gegenpruefer")["effort"].asText())
        assertTrue(guard.exists())
    }
}
