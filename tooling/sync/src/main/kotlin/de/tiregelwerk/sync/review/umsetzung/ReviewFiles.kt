package de.tiregelwerk.sync.review.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import java.nio.file.Path

/**
 * Dateien und Sichten des Schritts `review`. Die fünf Sichten und ihre Zeilen stehen auch in
 * `.claude/agents/pruefer.md` und (als Namen) in `schema/review.json`; `ReviewSightsTest` hält sie gleich.
 */
internal object ReviewFiles {
    const val INPUT = "review-input.yaml"
    const val ANSWER = "review-answer.yaml"

    /** Kopie der Befundliste im Lauf, Fixpunkt für den Vergleich nach `fix`. */
    const val STAND = "review-stand.yaml"

    /** Der bei `review-list` geprüfte Commit (`git rev-parse HEAD`), Anfang des Diffs der Fix-Commits für die Abnahme. */
    const val COMMIT = "review-commit.txt"

    /** Ein ganzer Commit-Hash (SHA-1 oder SHA-256): kein Ref, kein Schalter für `git diff`. */
    val HASH = Regex("[0-9a-f]{40}|[0-9a-f]{64}")

    /** `git rev-parse HEAD` in [root] als ganzer Commit-Hash; [command] nennt den Befehl in den Meldungen. */
    fun headCommit(
        root: Path,
        runner: Runner,
        command: String,
    ): String {
        val commit = Git(runner, command).ok(root, "rev-parse", "HEAD")
        require(HASH.matches(commit)) { "$command: git rev-parse HEAD in $root lieferte keinen Commit-Hash: $commit" }
        return commit
    }

    val ROWS_BY_SIGHT =
        linkedMapOf(
            "belege" to 1..3,
            "einheitlichkeit" to 4..7,
            "vollstaendigkeit" to 8..9,
            "aenderungsart" to 10..12,
            "llm" to 13..14,
        )

    val ROWS = ROWS_BY_SIGHT.values.flatMap { it }

    /** Zeilen, zu denen das Werkzeug eine Vorabprüfung liefert (`maschinell` in der Eingabe); alle liegen in der Sicht `aenderungsart`. */
    val MACHINE_ROWS = setOf(10, 11, 12)
    val MACHINE_VALUES = setOf("ok", "nicht betroffen", "befund")

    const val ART_NEU = "neu"
    const val ART_SPEC = "spec"
    const val ART_KORREKTUR = "korrektur"

    /** Arten, die der Modus des Auftrags liefert (`RunFiles.mode`). */
    val ARTS = setOf(ART_NEU, ART_SPEC, ART_KORREKTUR)

    /** Stichwort in `lastChange.note` eines Fakts, der eine Lücke aus einer unveränderten Quelle füllt. */
    const val GAP = "Lücke"

    const val DATA = "data/"
    const val MODEL = "data/model/"
    const val FACTS = "data/facts/"
    const val SOURCES = "data/sources/"
    const val ARCHIVE = "archive/"

    /** Nur diese Verzeichnisse enthalten Einträge, die das Werkzeug prüft (`data/meta.yaml`, `data/LICENSE` nicht). */
    private val ENTRY_DIRS = listOf(MODEL, FACTS, SOURCES)

    fun isEntryFile(path: String) = ENTRY_DIRS.any { path.startsWith(it) } && path.endsWith(".yaml")

    /** Git-Schalter vor dem Befehl: Pfade mit Umlaut oder Leerzeichen kommen unzitiert zurück. */
    val GIT_PLAIN = arrayOf("-c", "core.quotePath=false")

    /** Je Datei die Zeilen der Vorabprüfung und ihr Wert; die Form prüft `check --step review`. */
    fun machineRows(input: JsonNode): Map<String, Map<Int, String>> =
        input.list("maschinell").associate { e ->
            val rows = e["antworten"]
            e.str("eintrag").orEmpty() to
                rows
                    ?.fieldNames()
                    ?.asSequence()
                    ?.mapNotNull { k -> k.toIntOrNull()?.let { it to rows[k].asText() } }
                    ?.toMap()
                    .orEmpty()
        }

    fun sightOf(row: Int) = ROWS_BY_SIGHT.entries.first { row in it.value }.key
}
