package de.tiregelwerk.sync.gemeinsam.umsetzung

import java.io.IOException
import java.nio.file.Path

/** git-Aufrufe der Prüfungen: [call] liefert jedes Ergebnis, [ok] wirft bei Exit ungleich 0. */
internal class Git(
    private val runner: Runner,
    private val command: String = "preflight",
) {
    fun call(
        dir: Path,
        vararg args: String,
    ): ProcResult =
        try {
            runner.run(dir, listOf("git") + args)
        } catch (e: IOException) {
            ProcResult(NOT_RUN, "", e.message.orEmpty())
        }

    fun ok(
        dir: Path,
        vararg args: String,
    ): String {
        val r = call(dir, *args)
        require(r.exit == 0) {
            "$command: git ${args.joinToString(" ")} in $dir fehlgeschlagen: ${r.err.trim()}. " +
                "Abhilfe: git installiert und $dir ein intaktes Git-Verzeichnis? Befehl dort von Hand ausführen"
        }
        return r.out.trim()
    }

    /** Der erste Eintrag von `git worktree list` ist der Haupt-Checkout. */
    fun mainCheckout(dir: Path): Path {
        val first = ok(dir, "worktree", "list", "--porcelain").lineSequence().first()
        return Path.of(first.removePrefix("worktree ")).toRealPath()
    }

    /** Der Haupt-Checkout des Repos von [dir]. Wirft, wenn [dir] nicht seine Wurzel ist. */
    fun requireMainCheckout(dir: Path): Path {
        val real = dir.toRealPath()
        val main = mainCheckout(real)
        require(real == main) { "$command: $real ist nicht der Haupt-Checkout. Abhilfe: in $main starten" }
        return main
    }

    private companion object {
        const val NOT_RUN = -1
    }
}
