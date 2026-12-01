package de.tiregelwerk.sync

import com.fasterxml.jackson.databind.JsonNode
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
import kotlin.test.assertFalse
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

    private fun blockedWith(
        profile: String,
        input: Map<String, Any?>,
        message: String,
    ) {
        val (code, err) = run(profile, "Bash", input)
        assertEquals(2, code, "$profile $input sollte blockiert sein")
        assertTrue(err.startsWith("agent-guard: $message"), "$input: $err")
    }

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
            assertGuardHook(fm, name, name)
        }
    }

    @Test
    fun `reviewer darf Tests offline, Suche und lesendes git ausführen`() {
        listOf(
            "./gradlew test koverXmlReport --offline",
            "./gradlew :tooling:sync:test --tests de.tiregelwerk.sync.AgentsTest --offline",
            "grep -rn KT data",
            "git diff --no-ext-diff --no-textconv main...HEAD",
            "git diff --no-ext-diff --no-textconv --stat main...HEAD",
            "git diff --no-ext-diff --no-textconv --name-status main...HEAD -- tooling",
            "git log --no-ext-diff --no-textconv -p -S 'muster'",
            "git log --no-ext-diff --no-textconv --oneline HEAD~3..HEAD",
            "git show --no-ext-diff --no-textconv HEAD:CLAUDE.md",
            "git blame --no-ext-diff --no-textconv CLAUDE.md",
            "git merge-base main HEAD",
            "git rev-parse HEAD",
            "git ls-files tooling",
        ).forEach { allowed("reviewer", "Bash", bash(it)) }
    }

    @Test
    fun `reviewer darf kein schreibendes git, kein Netz und keine Verkettung ausführen`() {
        listOf(
            "git push",
            "git commit -m x",
            "git checkout main",
            "git status",
            "git",
        ).forEach { blockedWith("reviewer", bash(it), "git nur lesend:") }
        blockedWith("reviewer", bash("git -C /tmp diff"), "git nur lesend:")
        blockedWith("reviewer", bash("git -c core.pager=x diff"), "git nur lesend:")
        listOf(
            "git diff --no-ext-diff --no-textconv --output=x.txt",
            "git diff --no-ext-diff --no-textconv --output x.txt",
            "git diff --no-ext-diff --no-textconv -o x.txt",
            "git diff --no-ext-diff --no-textconv --ext-diff",
            "git log --no-ext-diff --no-textconv --textconv",
            "git log --no-ext-diff --no-textconv --exec=x",
            "git log --no-ext-diff --no-textconv --upload-pack=x",
            "git diff --no-ext-diff --no-textconv --outp=x.txt",
        ).forEach { blockedWith("reviewer", bash(it), "git-Option nicht erlaubt:") }
        listOf("git diff main...HEAD", "git log -p", "git show --no-ext-diff HEAD:CLAUDE.md", "git blame CLAUDE.md")
            .forEach { blockedWith("reviewer", bash(it), "git ") }
        blockedWith("reviewer", bash("git diff 'offen"), "Aufruf nicht lesbar")
        blockedWith("reviewer", bash("git diff | tee x"), "Bash nur als einzelner Aufruf")
        listOf("curl https://x", "npm audit", "osv-scanner -r data").forEach { blockedWith("reviewer", bash(it), "Erlaubt:") }
    }

    @Test
    fun `reviewer kommt per Shell-Expansion nicht an gesperrte git-Optionen`() {
        listOf(
            "git diff --no-ext-diff --no-textconv {--output=x.txt,HEAD}",
            "git log --no-ext-diff --no-textconv {--ext-diff,-p}",
            "git log --no-ext-diff --no-textconv -- data/*",
            "git log --no-ext-diff --no-textconv -- 'data/?'",
            "git log --no-ext-diff --no-textconv !x",
        ).forEach { blockedWith("reviewer", bash(it), "git: nur einfache Argumente") }
        listOf(
            "git diff --no-ext-diff --no-textconv ~/x HEAD",
            "git log --no-ext-diff --no-textconv =ls",
            "git log --no-ext-diff --no-textconv ^x",
            "git log --no-ext-diff --no-textconv --format=x HEAD:~/y",
        ).forEach { blockedWith("reviewer", bash(it), "git-Argument nicht erlaubt") }
    }

    @Test
    fun `reviewer liest per git nichts außerhalb des Lesebereichs`() {
        listOf(
            "git diff --no-ext-diff --no-textconv --no-index /etc/hosts /dev/null",
            "git diff --no-ext-diff --no-textconv -O/etc/hosts",
            "git blame --no-ext-diff --no-textconv --contents=/etc/hosts CLAUDE.md",
            "git log --no-ext-diff --no-textconv -L1,2:CLAUDE.md",
        ).forEach { blockedWith("reviewer", bash(it), "git-Option nicht erlaubt") }
        listOf(
            "git show --no-ext-diff --no-textconv HEAD:archive/2020/x.yaml",
            "git show --no-ext-diff --no-textconv HEAD:.git/config",
            "git log --no-ext-diff --no-textconv -p -- archive",
            "git diff --no-ext-diff --no-textconv main...HEAD -- archive/2020/x.yaml",
            "git ls-files archive",
            "git ls-files :/archive",
            "git blame --no-ext-diff --no-textconv ../aussen.txt",
            "git blame --no-ext-diff --no-textconv /etc/hosts",
            "git log --no-ext-diff --no-textconv -- data/aussen",
        ).forEach { blockedWith("reviewer", bash(it), "git-Pfad außerhalb des Lesebereichs") }
    }

    @Test
    fun `reviewer startet gradlew nur offline mit Tests und Kover`() {
        listOf("./gradlew test", "./gradlew check").forEach { blockedWith("reviewer", bash(it), "gradlew nur als") }
        listOf(
            "./gradlew -I evil.gradle test --offline",
            "./gradlew -p /tmp test --offline",
            "./gradlew --include-build x test --offline",
            "./gradlew -Dx=y test --offline",
            "./gradlew dependencyCheckAnalyze --offline",
            "./gradlew test --tests x* --offline",
        ).forEach { blockedWith("reviewer", bash(it), "gradlew-Argument nicht erlaubt") }
    }

    @Test
    fun `reviewer schreibt keine Datei und liest nicht in git, archive oder der Projektwurzel`() {
        listOf("data/facts/x.yaml", "CLAUDE.md", "tooling/x.kt", ".claude/agents/x.md").forEach {
            blocked("reviewer", "Write", file(it))
            blocked("reviewer", "Edit", file(it))
        }
        allowed("reviewer", "Read", file("CLAUDE.md"))
        allowed("reviewer", "Grep", mapOf("pattern" to "KT", "path" to "data"))
        allowed("reviewer", "Glob", mapOf("pattern" to "**/*.yaml", "path" to "data"))
        blocked("reviewer", "Read", file(".git/config"))
        blocked("reviewer", "Read", file("archive/2020/x.yaml"))
        listOf(".", root.toString()).forEach {
            blocked("reviewer", "Grep", mapOf("pattern" to "KT", "path" to it))
            blocked("reviewer", "Glob", mapOf("pattern" to "**/*.yaml", "path" to it))
        }
        blocked("reviewer", "Glob", mapOf("pattern" to "../archive/**", "path" to "data"))
        blocked("reviewer", "Glob", mapOf("pattern" to "/etc/*", "path" to "data"))
    }

    @Test
    fun `bearbeiter schreibt nie in die Befundliste`() {
        // R-006: status und nachweis in review/<pr>.yaml setzt die Hauptsitzung, nicht der Agent, der die Befunde behebt.
        blocked("bearbeiter", "Write", file("review/1.yaml"))
        blocked("bearbeiter", "Edit", file("review/1.yaml"))
    }

    @Test
    fun `bearbeiter bekommt kein git, weil sein Profil git nicht freischaltet`() {
        listOf("git diff", "git log", "git show HEAD:CLAUDE.md").forEach { blockedWith("bearbeiter", bash(it), "Erlaubt:") }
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
        val hook = fm["hooks"]["PreToolUse"][0]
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

    /** `.claude/rechte.md` beschreibt genau die Profile, die der Hook durchsetzt, und jeder Agent nutzt eines davon. */
    @Test
    fun `rechte md nennt genau die Profile des Hooks, jeder Agent nutzt eines davon`() {
        val p = ProcessBuilder("python3", guard.toString()).start()
        p.outputStream.close()
        assertTrue(p.waitFor(20, TimeUnit.SECONDS))
        val message = p.errorStream.readAllBytes().decodeToString()
        val hookProfiles =
            message
                .substringAfter("(")
                .substringBefore(")")
                .split(", ")
                .toSet()
        assertTrue("reviewer" in hookProfiles, "Profile aus dem Hook nicht lesbar: $message")

        val documented =
            claude
                .resolve("rechte.md")
                .readText()
                .lines()
                .mapNotNull { Regex("^\\| `([a-z]+)` \\|").find(it)?.groupValues?.get(1) }
                .toSet()
        assertEquals(hookProfiles, documented, "Profile in rechte.md und im Hook")

        Files.list(claude.resolve("agents")).use { files ->
            files.filter { it.fileName.toString().endsWith(".md") }.forEach { file ->
                val name = file.fileName.toString().removeSuffix(".md")
                val command = frontmatter(name)["hooks"]["PreToolUse"][0]["hooks"][0]["command"].asText()
                assertTrue(command.substringAfterLast(" ") in documented, "$name: Profil fehlt in rechte.md")
            }
        }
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
            assertGuardHook(fm, name, name)
        }
        assertEquals("medium", frontmatter("extractor")["effort"].asText())
        assertEquals("high", frontmatter("gegenpruefer")["effort"].asText())
        assertTrue(guard.exists())
    }
}
