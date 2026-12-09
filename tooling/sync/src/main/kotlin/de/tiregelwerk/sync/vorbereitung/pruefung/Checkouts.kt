package de.tiregelwerk.sync.vorbereitung.pruefung

import java.nio.file.Path

/** Die beiden Ordner eines Laufs. */
internal class Checkouts(
    val worktree: Path,
    val main: Path,
)
