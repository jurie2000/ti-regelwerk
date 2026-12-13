package de.tiregelwerk.sync.gemeinsam.umsetzung

import com.fasterxml.jackson.databind.ObjectMapper
import de.tiregelwerk.sync.abnahme.umsetzung.AbnahmeInput
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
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
        listOf("runs/r1/text/gemSpec_KT", "data/facts", "archive/2020", "schema").forEach { root.resolve(it).createDirectories() }
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false), "git fehlt")
        git(root, "init", "-q")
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

    private fun git(
        dir: Path,
        vararg args: String,
    ) = assertEquals(
        0,
        ProcessBuilder("git", "-C", dir.toString(), *args)
            .redirectErrorStream(true)
            .start()
            .also { it.inputStream.readAllBytes() }
            .waitFor(),
    )

    /** Commit in `repo` anlegen und daneben einen Worktree wie im Pflege-Lauf. */
    private fun worktree(
        repo: Path,
        wt: Path = tmp.resolve("repo-sync-1"),
    ): Path {
        git(repo, "init", "-q")
        repo.resolve("x.txt").writeText("x\n")
        git(repo, "add", "x.txt")
        git(repo, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "init")
        git(repo, "worktree", "add", "-q", "--detach", wt.toString())
        return wt.toRealPath()
    }

    @Test
    fun `mit Worktree sind relative Pfade und Aufrufe ohne Stand gesperrt, die Meldung nennt den Pfad`() {
        val wt = worktree(root)
        listOf(
            "bearbeiter" to "grep -rn F-KT data",
            "bearbeiter" to "./gradlew check --offline",
            "reviewer" to "./gradlew test --offline",
            "reviewer" to "git rev-parse HEAD",
        ).forEach { (profile, cmd) ->
            val (code, err) = run(profile, "Bash", bash(cmd))
            assertEquals(2, code, cmd)
            assertTrue(wt.toString() in err, "$cmd: $err")
        }
        for (profile in listOf("bearbeiter", "pruefer", "abnahme")) {
            val (code, err) = run(profile, "Grep", mapOf("path" to "data", "pattern" to "x"))
            assertEquals(2, code, profile)
            assertTrue("$wt/data" in err, err)
            allowed(profile, "Grep", mapOf("path" to "$wt/data", "pattern" to "x"))
        }
        blocked("extractor", "Write", file("runs/r1/candidates.yaml"))
        blocked("extractor", "Edit", file("runs/r1/candidates.yaml"))
        allowed("extractor", "Edit", file("$wt/runs/r1/candidates.yaml"))
        allowed("bearbeiter", "Bash", bash("grep -rn F-KT $wt/data"))
        allowed("bearbeiter", "Bash", bash("./gradlew check --offline -p $wt"))
        allowed("reviewer", "Bash", bash("./gradlew test --offline -p $wt"))
        allowed("reviewer", "Bash", bash("git -C $wt rev-parse HEAD"))
        allowed("reviewer", "Bash", bash("git -C $wt diff --no-ext-diff --no-textconv HEAD -- x.txt"))
        listOf(
            "git -C ${tmp.resolve("aussen")} rev-parse HEAD",
            "git -C $wt push",
            "git -C $wt ls-files archive",
            "git -C $wt -c core.pager=x diff",
            "./gradlew test --offline -p ${tmp.resolve("aussen")}",
        ).forEach { blocked("reviewer", "Bash", bash(it)) }
    }

    @Test
    fun `ohne git worktree list sind relative Pfade gesperrt und die Meldung nennt die Ursache`() {
        root.resolve(".git").toFile().deleteRecursively()
        listOf(
            run("pruefer", "Read", file("data/meta.yaml")),
            run("bearbeiter", "Bash", bash("./gradlew check --offline")),
            run("pruefer", "Read", file("/etc/passwd")),
            run("bearbeiter", "Bash", bash("grep -rn x /etc")),
        ).forEach { (code, err) ->
            assertEquals(2, code)
            assertTrue("git worktree list" in err, err)
        }
        allowed("pruefer", "Read", file("$root/CLAUDE.md"))
    }

    @Test
    fun `pruefer schreibt nur review-answer yaml, abnahme gar nichts`() {
        allowed("pruefer", "Write", file("runs/r1/review-answer.yaml"))
        blocked("pruefer", "Write", file("runs/r1/review-input.yaml"))
        blocked("pruefer", "Write", file("runs/r1/candidates.yaml"))
        blocked("pruefer", "Write", file("data/model/components/x.yaml"))
        blocked("pruefer", "Write", file("rules/vocabulary.yaml"))
        blocked("pruefer", "Write", file("review/1.yaml"))
        blocked("pruefer", "Write", file("runs/r1/../../review-answer.yaml"))
        blocked("abnahme", "Write", file("runs/r1/review-answer.yaml"))
    }

    @Test
    fun `bearbeiter schreibt data, proposal md und rules vocabulary yaml, sonst nichts in rules`() {
        allowed("bearbeiter", "Write", file("rules/vocabulary.yaml"))
        allowed("bearbeiter", "Edit", file("rules/vocabulary.yaml"))
        allowed("bearbeiter", "Write", file("data/facts/gemSpec_X.yaml"))
        allowed("bearbeiter", "Write", file("runs/r1/proposal.md"))
        blocked("bearbeiter", "Write", file("rules/daten.md"))
        blocked("bearbeiter", "Write", file("rules/abnahme.md"))
        blocked("bearbeiter", "Write", file("rules/referenz/data/facts/gemSpec_Beispiel.yaml"))
        blocked("bearbeiter", "Write", file("runs/r1/review-answer.yaml"))
    }

    @Test
    fun `die neuen Schreibrechte folgen keinen Symlinks`() {
        root.resolve("rules").createDirectories()
        root.resolve("rules/daten.md").writeText("x")
        Files.createSymbolicLink(root.resolve("runs/r1/review-answer.yaml"), root.resolve("rules/daten.md"))
        blocked("pruefer", "Write", file("runs/r1/review-answer.yaml"))
        Files.createSymbolicLink(root.resolve("runs/r2"), root.resolve("rules"))
        blocked("pruefer", "Write", file("runs/r2/review-answer.yaml"))
        Files.createSymbolicLink(root.resolve("rules/vocabulary.yaml"), root.resolve("rules/daten.md"))
        blocked("bearbeiter", "Write", file("rules/vocabulary.yaml"))
    }

    @Test
    fun `die neuen Muster treffen nur den genauen Pfad`() {
        listOf(
            "runs/r1/review-answer.yaml.bak",
            "runs/r1/review-answer.yml",
            "runs/r1/review-answer-x.yaml",
            "runs/r1/sub/review-answer.yaml",
            "runs/review-answer.yaml",
            "runs/.x/review-answer.yaml",
            "runs/-x/review-answer.yaml",
            "runs/${"a".repeat(65)}/review-answer.yaml",
        ).forEach { blocked("pruefer", "Write", file(it)) }
        allowed("pruefer", "Write", file("runs/${"a".repeat(64)}/review-answer.yaml"))
        allowed("pruefer", "Edit", file("runs/r1/review-answer.yaml"))
        listOf("rules/vocabulary.yaml.bak", "rules/vocabulary.yml", "rules/sub/vocabulary.yaml", "vocabulary.yaml")
            .forEach { blocked("bearbeiter", "Write", file(it)) }
    }

    @Test
    fun `die neuen Schreibrechte gelten im Worktree des Pflege-Laufs, nur mit absolutem Pfad`() {
        val wt = worktree(root)
        allowed("pruefer", "Write", file("$wt/runs/r1/review-answer.yaml"))
        blocked("pruefer", "Write", file("$wt/data/x.yaml"))
        blocked("pruefer", "Write", file("runs/r1/review-answer.yaml"))
        blocked("pruefer", "Write", file("$wt/runs/r1/../../data/x.yaml"))
        allowed("bearbeiter", "Write", file("$wt/rules/vocabulary.yaml"))
        blocked("bearbeiter", "Write", file("$wt/rules/daten.md"))
    }

    @Test
    fun `jeder Schreibpfad aus der Tabelle in rechte md ist für sein Profil im Hook erlaubt`() {
        val rows =
            claude
                .resolve("rechte.md")
                .readText()
                .lines()
                .filter { it.startsWith("| `") }
        var checked = 0
        for (row in rows) {
            val cells = row.split("|").map { it.trim() }
            val profile = cells[1].trim('`')
            Regex("`([^`]+)`").findAll(cells[4]).map { it.groupValues[1] }.forEach { path ->
                val concrete = path.replace("<id>", "r1").let { if (it.endsWith("/")) it + "x.yaml" else it }
                allowed(profile, "Write", file(concrete))
                checked++
            }
        }
        assertEquals(8, checked, "extractor 2, gegenpruefer 1, lueckenpruefer 1, bearbeiter 3, pruefer 1")
    }

    @Test
    fun `gegenpruefer liest verify-input yaml, ändert nur verified yaml`() {
        allowed("gegenpruefer", "Read", file("runs/r1/verify-input.yaml"))
        blocked("gegenpruefer", "Edit", file("runs/r1/verify-input.yaml"))
        allowed("gegenpruefer", "Edit", file("runs/r1/verified.yaml"))
        blocked("gegenpruefer", "Edit", file("runs/r1/candidates.yaml"))
        listOf(
            "runs/r1/verify-input.yaml.bak",
            "runs/r1/verify-inputXyaml",
            "runs/r1/x/verify-input.yaml",
            "verify-input.yaml",
        ).forEach { blocked("gegenpruefer", "Read", file(it)) }
        blocked("gegenpruefer", "Write", file("runs/r1/verify-input.yaml"))
    }

    @Test
    fun `git -C prüft Pfade gegen den genannten Worktree und nimmt genau eine Wurzel`() {
        val wt = worktree(root)
        Files.createSymbolicLink(wt.resolve("raus"), tmp.resolve("aussen"))
        blockedWith("reviewer", bash("git -C $wt log --no-ext-diff --no-textconv -- raus"), "git-Pfad außerhalb")
        blockedWith("reviewer", bash("git -C $wt ls-files $wt/x.txt"), "git-Pfad außerhalb")
        allowed("reviewer", "Bash", bash("git -C $root rev-parse HEAD"))
        listOf(
            "git -C $wt/runs rev-parse HEAD",
            "git -C . rev-parse HEAD",
            "git -C $wt -C ${tmp.resolve("aussen")} rev-parse HEAD",
            "git -C $wt",
            "git -C",
        ).forEach { blocked("reviewer", "Bash", bash(it)) }
    }

    @Test
    fun `ein gelöschter, nicht geprunter Worktree zählt nicht`() {
        val wt = worktree(root)
        wt.toFile().deleteRecursively()
        allowed("pruefer", "Read", file("data/meta.yaml"))
        allowed("bearbeiter", "Bash", bash("./gradlew check --offline"))
        blocked("reviewer", "Bash", bash("./gradlew test --offline -p $wt"))
    }

    @Test
    fun `verschachtelter Worktree unter der Projektwurzel nutzt seine eigene Wurzel`() {
        val wt = worktree(root, root.resolve(".claude/worktrees/x").toAbsolutePath())
        wt
            .resolve("archive/2020")
            .createDirectories()
            .resolve("a.txt")
            .writeText("x\n")
        blocked("pruefer", "Read", file("$wt/archive/2020/a.txt"))
        blocked("pruefer", "Read", file("$wt/.git"))
        blocked("reviewer", "Bash", bash("ls -R $wt"))
        allowed("extractor", "Write", file("$wt/runs/r1/candidates.yaml"))
    }

    @Test
    fun `unerwarteter Fehler in der Prüfung sperrt mit Exit 2`() {
        val (code, err) = run("pruefer", "Read", mapOf("file_path" to 1))
        assertEquals(2, code, err)
        assertTrue("Prüfung fehlgeschlagen" in err, err)
    }

    private fun bash(cmd: String) = mapOf("command" to cmd)

    private fun file(path: String) = mapOf("file_path" to path)

    @Test
    fun `bearbeiter darf nur offline check und den Validator über gradlew starten`() {
        allowed("bearbeiter", "Bash", bash("./gradlew check --offline"))
        allowed("bearbeiter", "Bash", bash("./gradlew :tooling:validate:run --offline"))
        allowed("bearbeiter", "Bash", bash("  ./gradlew check --offline --console=plain  "))
        allowed("bearbeiter", "Bash", bash("./gradlew -q :tooling:validate:run --args=\". --base origin/main\" --offline"))
        listOf(
            "./gradlew check",
            "./gradlew :tooling:validate:run",
            "./gradlew -q :tooling:sync:run --args=\"pr --run r1\" --offline",
            "./gradlew :tooling:sync:run --offline",
            "./gradlew -I data/x.gradle check --offline",
            "./gradlew -p data/x check --offline",
            "./gradlew --init-script x check --offline",
            "./gradlew check --offline -Dx=1",
        ).forEach { blocked("bearbeiter", "Bash", bash(it)) }
    }

    @Test
    fun `Suche kommt per Shell-Expansion nicht an fremde Pfade oder find-Ausdrücke`() {
        listOf("bearbeiter", "reviewer").forEach { profile ->
            listOf(
                "grep -rn {x,archive} data",
                "grep -rn x* data",
                "grep -rn ~ data",
                "grep -rn =x data",
                "grep -rn ^x data",
                "grep -rn x! data",
                "find schema -name {x,-delete}",
                "find schema -name x*",
                "grep -rn --include=*.txt x data",
            ).forEach { blocked(profile, "Bash", bash(it)) }
            listOf(
                "grep -rn 'x*' data",
                "grep -rn \"{x,archive}\" data",
                "find schema -name \"*.json\"",
                "grep -rn '--include=*.txt' x data",
            ).forEach { allowed(profile, "Bash", bash(it)) }
        }
    }

    @Test
    fun `Spalten Schreiben und Bash in rechte md entsprechen dem Hook`() {
        val rows =
            claude
                .resolve("rechte.md")
                .readText()
                .lines()
                .filter { Regex("^\\| `[a-z]+` \\|").containsMatchIn(it) }
                .map { row -> row.split("|").map { it.trim() } } // ["", "`profil`", agents, lesen, schreiben, bash, ""]
        assertTrue(rows.size >= 7, "Profiltabelle in rechte.md nicht lesbar")
        for (cells in rows) {
            val profile = cells[1].trim('`')
            if (cells[4] == "nichts") {
                listOf("CLAUDE.md", "data/facts/x.yaml", "review/1.yaml").forEach { blocked(profile, "Write", file(it)) }
            }
            if (cells[5] == "nein") blocked(profile, "Bash", bash("ls data")) else allowed(profile, "Bash", bash("ls data"))
        }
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
    fun `registrierter Worktree des Projekts gilt als Projektwurzel, fremde Pfade bleiben gesperrt`() {
        val repo = tmp.resolve("repo").createDirectories()
        val wt = worktree(repo)
        wt
            .resolve("runs/r1/text/gemSpec_KT")
            .createDirectories()
            .resolve("1.1.txt")
            .writeText("Text\n")
        val other = tmp.resolve("fremd/runs/r1").createDirectories()
        other.resolve("candidates.yaml").writeText("x\n")
        root = repo
        allowed("extractor", "Read", file("$wt/runs/r1/text/gemSpec_KT/1.1.txt"))
        allowed("extractor", "Write", file("$wt/runs/r1/candidates.yaml"))
        blocked("extractor", "Write", file("$wt/data/x.yaml"))
        blocked("extractor", "Read", file("$wt/.git"))
        blocked("extractor", "Write", file("$other/candidates.yaml"))
        blocked("extractor", "Read", file("${tmp.resolve("fremd")}/runs/r1/candidates.yaml"))
        allowed("gegenpruefer", "Read", file("$wt/runs/r1/text/gemSpec_KT/1.1.txt"))
        blocked("gegenpruefer", "Write", file("$wt/runs/r1/candidates.yaml"))
        allowed("bearbeiter", "Bash", bash("./gradlew check --offline -p $wt"))
        allowed("bearbeiter", "Bash", bash("./gradlew -q :tooling:validate:run --offline --project-dir $wt"))
        allowed("bearbeiter", "Bash", bash("grep -rn F-KT $wt/data"))
        listOf(
            "./gradlew check --offline -p $other",
            "./gradlew check --offline -p ${tmp.resolve("fremd")}",
            "./gradlew check --offline -p $wt/runs",
            "./gradlew check --offline -p data/x",
            "./gradlew check --offline -p",
            "./gradlew -q :tooling:sync:run --args=\"pr --run r1\" --offline -p $wt",
            "grep -rn x $other",
        ).forEach { blocked("bearbeiter", "Bash", bash(it)) }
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
    fun `lueckenpruefer liest nur Auftrag, Katalog und Auswahl und schreibt nur selection-review yaml`() {
        listOf("auftrag", "catalog", "selection").forEach { allowed("lueckenpruefer", "Read", file("runs/r1/$it.yaml")) }
        allowed("lueckenpruefer", "Grep", mapOf("path" to "runs/r1/catalog.yaml", "pattern" to "Konnektor"))
        allowed("lueckenpruefer", "Write", file("runs/r1/selection-review.yaml"))
        allowed("lueckenpruefer", "Edit", file("runs/r1/selection-review.yaml"))
        allowed("lueckenpruefer", "Read", file("runs/r1/selection-review.yaml"))
        listOf("runs/r1/selection.yaml", "runs/r1/auftrag.yaml", "runs/r1/candidates.yaml", "data/x.yaml", "CLAUDE.md").forEach {
            blocked("lueckenpruefer", "Write", file(it))
        }
        listOf(
            "runs/r1/candidates.yaml",
            "runs/r1/text/gemSpec_KT/1.1.txt",
            "CLAUDE.md",
            "runs/r1/../../CLAUDE.md",
            ".claude/rechte.md",
        ).forEach {
            blocked("lueckenpruefer", "Read", file(it))
        }
        blocked("lueckenpruefer", "Grep", mapOf("pattern" to "x"))
        blocked("lueckenpruefer", "Glob", mapOf("pattern" to "**/*"))
        blocked("lueckenpruefer", "Bash", bash("ls runs"))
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
            "grep -rn '--include=*.txt' x runs/r1/text",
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

    private val readOnly = listOf("pruefer", "abnahme")

    @Test
    fun `pruefer und abnahme schreiben nichts und haben kein Bash`() {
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
    fun `pruefer und abnahme lesen im Projekt, aber nicht in git oder archive`() {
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
    fun `abnahme liest die Eingabe aus agent-input unter runs, schreibt dort aber nichts`() {
        listOf(
            "abnahme/${AbnahmeInput.FULL_DIFF}",
            "abnahme/${AbnahmeInput.FIX_DIFF}",
            "abnahme/${AbnahmeInput.STEP4_DIFF}",
            "abnahme/${AbnahmeInput.PR_TEXT}",
            "review-stand.yaml",
        ).forEach {
            allowed("abnahme", "Read", file("runs/r1/$it"))
            blocked("abnahme", "Write", file("runs/r1/$it"))
        }
    }

    @Test
    fun `abnahme schreibt weder per Pfad mit Punkten noch in einen anderen Lauf, und nur sie liest ihre Eingabe`() {
        val diff = AbnahmeInput.FULL_DIFF
        listOf(
            "runs/r1/abnahme/../../../data/x.yaml",
            "runs/r1/abnahme/../review-stand.yaml",
            "runs/r2/abnahme/$diff",
            "runs/r1/abnahme/../../r2/abnahme/$diff",
        ).forEach {
            blocked("abnahme", "Write", file(it))
            blocked("abnahme", "Edit", file(it))
        }
        blocked("gegenpruefer", "Read", file("runs/r1/abnahme/$diff"))
        blocked("gegenpruefer", "Write", file("runs/r1/abnahme/$diff"))
        blocked("abnahme", "Read", file("runs/r1/abnahme/../../../.git/HEAD"))
        blocked("abnahme", "Read", file("runs/r1/abnahme/../../../archive/2020/x.yaml"))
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

    /** Aufruf wie aus `.claude/settings.json`: `--nach-agent`, `HOME` im Temp-Ordner (für `~/.claude/review-pakete`). */
    private fun runByAgent(
        payload: String,
        home: Path,
    ): Int {
        val p =
            ProcessBuilder("python3", guard.toString(), "--nach-agent")
                .also {
                    it.environment()["CLAUDE_PROJECT_DIR"] = root.toString()
                    it.environment()["HOME"] = home.toString()
                }.start()
        p.outputStream.use { it.write(payload.toByteArray()) }
        assertTrue(p.waitFor(20, TimeUnit.SECONDS))
        return p.exitValue()
    }

    private fun byAgent(
        agent: String?,
        tool: String,
        input: Map<String, Any?>,
        home: Path,
    ): Int {
        val payload = mutableMapOf<String, Any?>("tool_name" to tool, "tool_input" to input, "cwd" to root.toString())
        if (agent != null) payload["agent_type"] = agent
        return runByAgent(json.writeValueAsString(payload), home)
    }

    @Test
    fun `mitgebrachte Review-Agents laufen per --nach-agent unter Profil reviewer, alle anderen bleiben unberührt`() {
        val home = tmp.resolve("home").createDirectories()
        val pakete = home.resolve(".claude/review-pakete").createDirectories()
        pakete.resolve("README.md").writeText("Pakete\n")
        home
            .resolve(".ssh")
            .createDirectories()
            .resolve("id")
            .writeText("geheim\n")
        Files.createSymbolicLink(pakete.resolve("raus"), home.resolve(".ssh"))

        for (agent in listOf("test-reviewer", "architecture-reviewer", "instructions-reviewer")) {
            assertEquals(2, byAgent(agent, "Write", file("$root/data/x.yaml"), home), "$agent darf nicht schreiben")
            assertEquals(2, byAgent(agent, "Bash", bash("gh pr list"), home), "$agent: kein gh")
            assertEquals(0, byAgent(agent, "Read", file("$pakete/README.md"), home), "$agent liest review-pakete")
            assertEquals(0, byAgent(agent, "Read", file("~/.claude/review-pakete/README.md"), home), "$agent liest review-pakete per ~")
            assertEquals(
                0,
                byAgent(agent, "Grep", mapOf("path" to pakete.toString(), "pattern" to "x"), home),
                "$agent durchsucht review-pakete",
            )
            assertEquals(2, byAgent(agent, "Read", file("$pakete/../../.ssh/id"), home), "$agent: .. aus review-pakete heraus")
            assertEquals(2, byAgent(agent, "Read", file("$home/.ssh/id"), home), "$agent: außerhalb")
            assertEquals(2, byAgent(agent, "Bash", bash("grep -rn x $pakete"), home), "$agent: Bash-Suche nur im Projekt")
            assertEquals(
                0,
                byAgent(agent, "Glob", mapOf("path" to pakete.toString(), "pattern" to "*.md"), home),
                "$agent: Glob in review-pakete",
            )
            assertEquals(
                2,
                byAgent(agent, "Glob", mapOf("path" to pakete.toString(), "pattern" to "../../.ssh/*"), home),
                "$agent: Glob-Muster mit .. blockiert",
            )
            assertEquals(2, byAgent(agent, "Read", file("$pakete/raus/id"), home), "$agent: Symlink aus review-pakete heraus")
        }
        // Hauptsitzung, Explore und Repo-Agents mit eigenem Frontmatter-Hook prüft dieser Aufruf nicht.
        for (agent in listOf(null, "Explore", "pruefer")) {
            assertEquals(0, byAgent(agent, "Write", file("$root/data/x.yaml"), home), "$agent")
        }
        assertEquals(2, runByAgent("kaputt", home), "unlesbare Eingabe blockiert")
    }
}
