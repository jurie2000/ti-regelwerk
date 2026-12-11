package de.tiregelwerk.sync.abnahme.umsetzung

import de.tiregelwerk.sync.ablauf.umsetzung.Agent
import de.tiregelwerk.sync.ablauf.umsetzung.AgentInput
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `agent-input --agent abnahme` gegen echtes git: Basis auf `main`, Review-Commit, Fix, Merge eines Nebenzweigs. */
class AbnahmeInputGitTest {
    @TempDir
    lateinit var root: Path

    private val out get() = root.resolve("runs/r1/abnahme")

    private fun git(vararg args: String) =
        SystemRunner
            .run(root, listOf("git") + args)
            .also { check(it.exit == 0) { "git ${args.toList()}: ${it.err}" } }
            .out
            .trim()

    private fun put(
        path: String,
        text: String,
    ) = root.resolve(path).also { it.parent.createDirectories() }.writeText(text)

    private fun commit(message: String) {
        git("add", "-A")
        git("-c", "user.name=t", "-c", "user.email=t@example.org", "commit", "-q", "-m", message)
    }

    /** Gibt den Review-Commit zurück; HEAD ist danach der Merge-Commit. */
    private fun repo(): String {
        git("init", "-q", "-b", "main")
        // Die Arbeitsdateien des Laufs sind ignoriert wie im Repo, sonst landen sie im Diff.
        put(".gitignore", "runs/\nreview/\n")
        put("data/base.yaml", "id: base\n")
        commit("base")
        git("update-ref", "refs/remotes/origin/main", "HEAD")
        git("switch", "-q", "-c", "pr")
        put("data/vor-review.yaml", "id: vor\n")
        commit("vor dem Review")
        git("switch", "-q", "-c", "side")
        put("data/nebenzweig.yaml", "id: side\n")
        commit("Nebenzweig")
        git("switch", "-q", "pr")
        val review = git("rev-parse", "HEAD")
        put("data/Ä-ö.yaml", "id: umlaut\n")
        // Über 300 KB: ein Diff, der in eine Pipe passt, aber nicht in einen kleinen Puffer.
        put("data/gross.txt", (1..12_000).joinToString("") { "Zeile $it mit etwas Text\n" })
        commit("Fix")
        git("-c", "user.name=t", "-c", "user.email=t@example.org", "merge", "-q", "--no-ff", "-m", "Merge side", "side")
        return review
    }

    private fun prepare(review: String) {
        put("runs/r1/review-stand.yaml", "pr: 9\nstatus: offen\n")
        put("runs/r1/review-commit.txt", "$review\n")
        put("review/9.yaml", "pr: 9\nstatus: behoben\n")
        put("runs/r1/abnahme/pr-text.md", "Text\n")
        put("runs/r1/abnahme/gates.txt", "Stand ${git("rev-parse", "HEAD")}\ngrün\n")
    }

    @Test
    fun `die drei Diffs kommen aus echtem git, auch mit Merge, Umlaut im Dateinamen und großem Diff`() {
        val review = repo()
        prepare(review)
        AgentInput.run(root, "r1", Agent.ABNAHME)

        val step4 = out.resolve(AbnahmeInput.STEP4_DIFF).readText()
        assertContains(step4, "-status: offen")
        assertContains(step4, "+status: behoben")
        assertTrue(step4.indexOf("review-stand.yaml") < step4.indexOf("review/9.yaml"), "links der Review-Stand, rechts die Liste")

        val fix = out.resolve(AbnahmeInput.FIX_DIFF).readText()
        assertContains(fix, "data/Ä-ö.yaml")
        assertContains(fix, "data/gross.txt")
        assertContains(fix, "data/nebenzweig.yaml")
        assertFalse("vor-review.yaml" in fix, "nur Änderungen nach dem Review-Commit")
        assertFalse("base.yaml" in fix)

        val full = out.resolve(AbnahmeInput.FULL_DIFF).readText()
        listOf("data/vor-review.yaml", "data/Ä-ö.yaml", "data/gross.txt", "data/nebenzweig.yaml").forEach { assertContains(full, it) }
        assertFalse("base.yaml" in full, "die Basis selbst gehört nicht in den Diff")
        assertFalse("\"data/" in full, "Umlaute stehen im Klartext, nicht als Oktal-Escape")
        assertFalse("\u001b[" in full, "keine Farbcodes")
        assertTrue(full.length > 300_000, "${full.length} Zeichen")
    }

    @Test
    fun `ein Review-Commit, der kein Vorfahre von HEAD ist, bricht ab, ohne Diffs zu schreiben`() {
        repo()
        git("switch", "-q", "side")
        val other = git("rev-parse", "HEAD")
        git("switch", "-q", "pr")
        // Der Nebenzweig-Commit ist über den Merge ein Vorfahre; erst ein Commit außerhalb des Zweigs ist es nicht.
        git("switch", "-q", "-c", "fremd", "main")
        put("data/fremd.yaml", "id: fremd\n")
        commit("fremd")
        val foreign = git("rev-parse", "HEAD")
        git("switch", "-q", "pr")
        prepare(foreign)
        val e = assertThrows<IllegalArgumentException> { AgentInput.run(root, "r1", Agent.ABNAHME) }
        assertContains(e.message!!, "review-commit.txt: $foreign ist kein Vorfahre von HEAD")
        assertFalse(out.resolve(AbnahmeInput.FIX_DIFF).toFile().exists())
        // Ein Vorfahre geht, auch ein Commit des Nebenzweigs.
        put("runs/r1/review-commit.txt", "$other\n")
        AgentInput.run(root, "r1", Agent.ABNAHME)
        assertTrue(out.resolve(AbnahmeInput.FIX_DIFF).toFile().exists())
    }

    @Test
    fun `ein unbekannter Commit nennt die Datei und den git-Fehler`() {
        val review = repo()
        prepare(review)
        put("runs/r1/review-commit.txt", "${"0".repeat(40)}\n")
        val e = assertThrows<IllegalArgumentException> { AgentInput.run(root, "r1", Agent.ABNAHME) }
        assertContains(e.message!!, "review-commit.txt: git merge-base --is-ancestor")
    }
}
