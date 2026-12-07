package de.tiregelwerk.sync.vorbereitung.pruefung

import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import java.nio.file.Path
import java.time.Duration
import kotlin.io.path.isDirectory

/**
 * `preflight`: Vorbedingungen eines Pflege-Laufs, bevor ein Agent startet. Bestimmt Worktree und Haupt-Checkout (von
 * dort kommen Agents, Skills und Hook) und ruft [WorktreeCheck], [MainCheckoutCheck] und [HookCheck] auf. Ändert nichts
 * außer `git fetch`; Abweichungen stehen gesammelt in der Meldung.
 */
class Preflight(
    runner: Runner = SystemRunner,
    home: Path = Path.of(System.getProperty("user.home")),
    hookTimeout: Duration = Duration.ofSeconds(30),
) {
    private val git = Git(runner)
    private val worktreeCheck = WorktreeCheck(git)
    private val mainCheckoutCheck = MainCheckoutCheck(git, home)
    private val hookCheck = HookCheck(hookTimeout)

    /**
     * Liefert den absoluten Worktree-Pfad; wirft `IllegalArgumentException` mit allen Abweichungen. [session] ist das
     * Verzeichnis der Claude-Sitzung (`CLAUDE_PROJECT_DIR`); ohne Angabe gilt der Haupt-Checkout.
     */
    fun run(
        root: Path,
        session: Path? = null,
    ): Path {
        val c = checkouts(root)
        val problems = worktreeCheck.problems(c.worktree) + mainCheckoutCheck.problems(c, session) + hookCheck.problems(c)
        require(problems.isEmpty()) { "preflight: ${problems.size} Probleme\n" + problems.joinToString("\n") { "- $it" } }
        return c.worktree
    }

    private fun checkouts(root: Path): Checkouts {
        require(root.isDirectory()) {
            "preflight: $root ist kein Verzeichnis. Abhilfe: --root mit dem absoluten Worktree-Pfad angeben"
        }
        val worktree = root.toRealPath()
        val top = Path.of(git.ok(worktree, "rev-parse", "--show-toplevel")).toRealPath()
        require(top == worktree) {
            "preflight: $worktree ist nicht die Wurzel des Worktrees. Abhilfe: --root $top"
        }
        // Der erste Eintrag von `git worktree list` ist der Haupt-Checkout.
        val first = git.ok(worktree, "worktree", "list", "--porcelain").lineSequence().first()
        val main = Path.of(first.removePrefix("worktree ")).toRealPath()
        require(main != worktree) {
            "preflight: $worktree ist der Haupt-Checkout. Worktree anlegen: git worktree add --detach <pfad> origin/main"
        }
        return Checkouts(worktree, main)
    }
}
