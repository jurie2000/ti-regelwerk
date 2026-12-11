package de.tiregelwerk.sync.review.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isRegularFile

/**
 * Vorabprüfung der Zeilen 10 bis 12 des `pruefer` (Sicht `aenderungsart`), je geänderter Datei gegen den Stand der Basis. Sie
 * ist eine Hilfe, keine Entscheidung: Der `pruefer` beantwortet alle Zeilen nach eigenem Urteil. Das Werkzeug meldet nur
 * objektive Regelverstöße (`ArtRule`, `PreviousRule`, `CorrectionRule`) und lässt eine Zeile ohne mögliche Aussage weg. Nicht geprüft: das Datum von
 * `validUntil` im alten Stand, dazu gibt es keine Regel. Gelesen wird nur aus git (`ReviewSource`).
 */
internal class ReviewMachine(
    root: Path,
    proposal: Path,
    private val art: String,
    git: Git,
    base: String,
) {
    private val source = ReviewSource(root, git, base)
    private val correction = CorrectionRule(art, if (proposal.isRegularFile()) Files.readString(proposal) else "", source::dependents)

    fun answers(changed: List<String>): List<Map<String, Any>> {
        val rows = changed.map { it to answer(it) }
        // Eine gelöschte Datei hat keine eigene Zeile in der Eingabe, ihr Befund hängt an der ersten geänderten.
        rows.firstOrNull()?.let { (file, first) ->
            source.removed().forEach {
                first.problem(
                    ArtRule.lossRow(art),
                    file,
                    "Datei $it wurde gelöscht und nicht nach archive/ verschoben",
                    "Datei wiederherstellen; Abgelaufenes verschiebt nur der archive-Befehl",
                )
            }
        }
        return rows.map { (file, r) -> r.entry(file) }
    }

    private fun answer(file: String): ReviewRows {
        val rows = ReviewRows()
        if (!ReviewFiles.isEntryFile(file)) return rows
        val state = source.state(file)
        ArtRule.check(art, state, rows)
        ArtRule.history(art, state, rows)
        PreviousRule.check(art, state, rows)
        correction.check(state, rows)
        return rows
    }
}
