package de.tiregelwerk.sync.vorbereitung.pruefung

import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import java.nio.file.Path
import kotlin.io.path.isDirectory

/** Ist der Arbeitsordner sauber und aktuell? */
internal class WorktreeCheck(
    private val git: Git,
) {
    fun problems(worktree: Path) = standProblems(worktree) + folderProblems(worktree) + ignoreProblems(worktree)

    private fun standProblems(worktree: Path): List<String> {
        val problems = mutableListOf<String>()
        val fetch = git.call(worktree, "fetch", "--quiet", "origin", "main")
        if (fetch.exit != 0) {
            problems += "git fetch origin main in $worktree fehlgeschlagen: ${fetch.err.trim()}. " +
                "Abhilfe: Netz, Remote origin und Zugangsdaten prüfen"
        }
        val head = git.ok(worktree, "rev-parse", "HEAD")
        val upstream = git.ok(worktree, "rev-parse", "origin/main")
        if (head != upstream) {
            problems += "Stand ${head.take(7)} ist nicht origin/main ${upstream.take(7)}: git -C $worktree checkout --detach origin/main"
        }
        val dirty = git.ok(worktree, "status", "--porcelain")
        if (dirty.isNotEmpty()) {
            problems += "Worktree hat Änderungen (Abhilfe: sichern oder verwerfen, sonst neuen Worktree anlegen):\n$dirty"
        }
        return problems
    }

    private fun folderProblems(worktree: Path) =
        FOLDERS.filterNot { worktree.resolve(it).isDirectory() }.map {
            "Ordner fehlt: $worktree/$it. Abhilfe: neuen Worktree von origin/main anlegen"
        }

    private fun ignoreProblems(worktree: Path) =
        IGNORED.mapNotNull { folder ->
            val r = git.call(worktree, "check-ignore", "-q", "$folder/x")
            when (r.exit) {
                0 -> null
                1 -> "Nicht in .gitignore: $folder/. Abhilfe: Eintrag in .gitignore per PR ergänzen"
                else -> "git check-ignore $folder/ fehlgeschlagen: ${r.err.trim()}. Abhilfe: Befehl in $worktree von Hand ausführen"
            }
        }

    private companion object {
        val FOLDERS = listOf("data", "schema", "rules", "playbooks", "tooling", ".claude")
        val IGNORED = listOf("runs", "review", ".herdr")
    }
}
