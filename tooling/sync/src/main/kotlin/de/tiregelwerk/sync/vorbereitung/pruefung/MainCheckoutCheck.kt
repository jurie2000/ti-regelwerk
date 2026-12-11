package de.tiregelwerk.sync.vorbereitung.pruefung

import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/** Wirken in der Sitzung die freigegebenen Regeln, Agents und Hooks? */
internal class MainCheckoutCheck(
    private val git: Git,
    private val home: Path,
) {
    fun problems(
        c: Checkouts,
        session: Path?,
    ) = sessionProblems(c.main, session) + sharedProblems(c) + untrackedProblems(c.main) + settingsProblems(c.main)

    private fun sessionProblems(
        main: Path,
        session: Path?,
    ): List<String> {
        if (session == null || (session.isDirectory() && session.toRealPath() == main)) return emptyList()
        return listOf(
            "Sitzung läuft in $session, nicht im Haupt-Checkout $main; Agents und Hook kämen von dort. " +
                "Abhilfe: Sitzung in $main starten",
        )
    }

    private fun sharedProblems(c: Checkouts): List<String> {
        val differing =
            listOf(c.main, c.worktree)
                .flatMap { files(it) }
                .distinct()
                .filter { bytes(c.main.resolve(it)) != bytes(c.worktree.resolve(it)) }
        if (differing.isEmpty()) return emptyList()
        return listOf(
            "Haupt-Checkout ${c.main} weicht ab (${differing.joinToString()}): git -C ${c.main} pull --ff-only, " +
                "lokale Änderungen vorher sichern",
        )
    }

    /** `-z`: ohne die Option stehen Pfade mit Umlauten maskiert in der Ausgabe und gälten als beidseits fehlend. */
    private fun files(
        dir: Path,
        vararg options: String,
    ) = git.ok(dir, "ls-files", "-z", *options, "--", ".claude", "playbooks").split('\u0000').filter { it.isNotEmpty() }

    private fun bytes(file: Path) = if (file.isRegularFile()) Files.readAllBytes(file).toList() else null

    /** Unversionierte (auch ignorierte) Dateien wirken in der Sitzung, fehlen aber im Vergleich der versionierten. */
    private fun untrackedProblems(main: Path): List<String> {
        val worktrees = otherWorktrees(main)
        val untracked =
            files(main, "--others")
                .map { main.resolve(it).normalize() }
                .filterNot { it.name == ".DS_Store" || isSettings(it) || worktrees.any(it::startsWith) }
        if (untracked.isEmpty()) return emptyList()
        return listOf("Unversionierte Dateien im Haupt-Checkout: ${untracked.joinToString()}. Abhilfe: entfernen oder per PR aufnehmen")
    }

    /**
     * Registrierte, noch vorhandene Worktrees unter `.claude/worktrees/` des Haupt-Checkouts: ihr Inhalt wirkt nicht in der
     * Sitzung des Haupt-Checkouts. Anderswo (etwa `.claude/agents/`) gilt keine Ausnahme.
     */
    private fun otherWorktrees(main: Path): List<Path> {
        val allowed = main.resolve(".claude/worktrees")
        return git
            .ok(main, "worktree", "list", "--porcelain")
            .split("\n\n")
            .filterNot { block -> block.lines().any { it.startsWith("prunable") } }
            .mapNotNull { block -> block.lines().firstOrNull { it.startsWith("worktree ") }?.removePrefix("worktree ") }
            .map { Path.of(it) }
            .filter { it.isDirectory() }
            .map { it.toRealPath() }
            .filter { it != main && it.startsWith(allowed) }
    }

    private fun isSettings(file: Path) = file.name.startsWith("settings") && file.name.endsWith(".json")

    private fun settingsProblems(main: Path): List<String> {
        val project = listOf("settings.json", "settings.local.json").map { main.resolve(".claude/$it") }
        // listOf: Path ist selbst Iterable, `project + path` hängte die Bestandteile an.
        return (project + listOf(home.resolve(".claude/settings.json"))).filter { it.isRegularFile() }.mapNotNull { file ->
            try {
                if (RunFiles.json.readTree(file.toFile())["disableAllHooks"]?.asBoolean() == true) {
                    "Hooks abgeschaltet: disableAllHooks in $file. Abhilfe: Eintrag entfernen"
                } else {
                    null
                }
            } catch (e: IOException) {
                "Einstellungen nicht lesbar: $file (${e.javaClass.simpleName}). Abhilfe: JSON korrigieren"
            }
        }
    }
}
