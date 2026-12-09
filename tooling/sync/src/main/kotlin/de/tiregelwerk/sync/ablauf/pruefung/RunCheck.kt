package de.tiregelwerk.sync.ablauf.pruefung

import de.tiregelwerk.sync.extract.pruefung.extract
import de.tiregelwerk.sync.gemeinsam.pruefung.checkProblems
import de.tiregelwerk.sync.triage.pruefung.triage
import de.tiregelwerk.sync.verify.pruefung.verify
import java.nio.file.NoSuchFileException
import java.nio.file.Path

/** Agent-Schritte, deren Ausgabe `check` prüft. */
enum class CheckStep {
    TRIAGE,
    EXTRACT,
    VERIFY,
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
     * fehlen (`assign-ids` vergibt dann keine ID). Ohne [gegenAuftrag] prüft `triage` nur den Aufbau, nicht den Inhalt gegen
     * den Auftrag (der Trockenlauf hat feste Fixtures).
     */
    fun requireValid(
        root: Path,
        runId: String,
        step: CheckStep,
        complete: Boolean = true,
        gegenAuftrag: Boolean = true,
    ) {
        val problems = problems(root, runId, step, complete, gegenAuftrag)
        require(problems.isEmpty()) { problems.joinToString("\n") }
    }

    fun problems(
        root: Path,
        runId: String,
        step: CheckStep,
        complete: Boolean = true,
        gegenAuftrag: Boolean = true,
    ): List<String> =
        checkProblems(root, runId) {
            when (step) {
                CheckStep.TRIAGE -> triage(gegenAuftrag)
                CheckStep.EXTRACT -> extract()
                CheckStep.VERIFY -> verify(complete)
            }
        }
}
