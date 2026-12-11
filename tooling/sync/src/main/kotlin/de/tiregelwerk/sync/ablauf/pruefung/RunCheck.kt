package de.tiregelwerk.sync.ablauf.pruefung

import de.tiregelwerk.sync.discover.pruefung.discover
import de.tiregelwerk.sync.extract.pruefung.extract
import de.tiregelwerk.sync.gemeinsam.pruefung.checkProblems
import de.tiregelwerk.sync.propose.pruefung.propose
import de.tiregelwerk.sync.review.pruefung.review
import de.tiregelwerk.sync.verify.pruefung.verify
import java.nio.file.NoSuchFileException
import java.nio.file.Path

/** Agent-Schritte, deren Ausgabe `check` prüft. */
enum class CheckStep {
    DISCOVER,
    EXTRACT,
    VERIFY,
    PROPOSE,
    REVIEW,
    ;

    val id = name.lowercase()

    companion object {
        fun of(id: String): CheckStep =
            requireNotNull(entries.firstOrNull { it.id == id }) {
                "Keine Prüfung für Schritt $id (erlaubt: ${entries.joinToString { it.id }})"
            }
    }
}

/**
 * `check`: prüft die Ausgabe eines Agent-Schritts (YAML lesbar, Pflichtfelder, erlaubte Werte) und wendet die
 * Textregeln des Datenlints schon auf die Aussagen der Kandidaten an. `scope`, `coverage` und `assign-ids` rufen
 * dieselbe Prüfung auf, bevor sie die Datei verwenden. Fehlt eine Eingabedatei, wirft die Prüfung
 * [NoSuchFileException].
 */
object RunCheck {
    /**
     * Wirft [IllegalArgumentException] mit allen Meldungen, eine je Zeile. Ohne [complete] darf in `verify` ein Urteil
     * fehlen (`assign-ids` vergibt dann keine ID).
     */
    fun requireValid(
        root: Path,
        runId: String,
        step: CheckStep,
        complete: Boolean = true,
    ) {
        val problems = problems(root, runId, step, complete)
        require(problems.isEmpty()) { problems.joinToString("\n") }
    }

    fun problems(
        root: Path,
        runId: String,
        step: CheckStep,
        complete: Boolean = true,
    ): List<String> =
        checkProblems(root, runId) {
            when (step) {
                CheckStep.DISCOVER -> discover()
                CheckStep.EXTRACT -> extract()
                CheckStep.VERIFY -> verify(complete)
                CheckStep.PROPOSE -> propose()
                CheckStep.REVIEW -> review()
            }
        }
}
