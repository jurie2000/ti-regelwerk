package de.tiregelwerk.sync.klaeren.umsetzung

import com.fasterxml.jackson.annotation.JsonUnwrapped
import com.fasterxml.jackson.core.JacksonException
import de.tiregelwerk.sync.gemeinsam.pruefung.shown
import de.tiregelwerk.sync.gemeinsam.umsetzung.Catalogs
import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import de.tiregelwerk.sync.gemeinsam.umsetzung.MODES
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import de.tiregelwerk.sync.gemeinsam.umsetzung.Words
import de.tiregelwerk.validate.Vocabulary
import java.nio.file.Files
import java.nio.file.Path

/**
 * Ergebnis von `find`. [mode] ist das erste Wort, wenn es ein Modus ist. [onlyIds] sagt, dass der Auftrag nur aus Modus und
 * Kennungen besteht, die es in `data/` gibt (Schnellpfad, keine Klärung nötig). [state] nennt den Vergleich mit `origin/main`.
 * Die Belege stehen in [evidence], ohne Urteil. Ihr Feld `truncated` nennt Listen, die gekürzt sind, mit ihrer vollen Länge.
 */
data class FindResult(
    val text: String,
    val mode: String?,
    val onlyIds: Boolean,
    val state: String,
    @get:JsonUnwrapped val evidence: Evidence,
)

/**
 * `find`: sucht zu einem vagen Satz Belege in `data/` des Haupt-Checkouts (Schritt „Auftrag klären“, vor dem Lauf). Prüft
 * zuerst, ob `data/` und `rules/vocabulary.yaml` dem Stand `origin/main` entsprechen, sonst bricht es mit Abhilfe ab. Liest nur,
 * schreibt nichts und urteilt nicht. Ist `origin/main` nicht abrufbar, steht das in [FindResult.state] und die Suche läuft trotzdem.
 */
class Find(
    runner: Runner = SystemRunner,
) {
    private val git = Git(runner, "find")

    fun run(
        root: Path,
        text: String,
    ): FindResult {
        val main = git.requireMainCheckout(root)
        val state = state(main)
        val data = Catalogs.load(main)
        val evidence = Search(data, synonyms(main)).run(text)
        val words = Words.split(text)
        val mode = words.firstOrNull()?.takeIf { it in MODES }
        val known = Catalogs.knownIds(data)
        val onlyIds = words.isEmpty() || (mode != null && words.drop(1).all { it in known })
        return FindResult(text, mode, onlyIds, state, evidence)
    }

    /** Beschreibt den Vergleich von `data/` mit `origin/main`. Weicht der Bestand ab, wäre „nicht gefunden“ nicht verlässlich. */
    private fun state(main: Path): String {
        val fetched = git.call(main, "fetch", "--quiet", "origin", "main").exit == 0
        require(fetched || git.call(main, "rev-parse", "--verify", "--quiet", "origin/main").exit == 0) {
            "find: origin/main fehlt und ist nicht abrufbar. Abhilfe: Netz, Remote origin und Zugangsdaten prüfen"
        }
        val differing = differing(main)
        require(differing.isEmpty()) {
            "find: ${differing.take(MAX_SHOWN).joinToString()} im Haupt-Checkout $main weicht von origin/main ab. " +
                "Abhilfe: git -C $main switch main, dann git -C $main pull --ff-only, lokale Änderungen vorher sichern"
        }
        return if (fetched) "data/ entspricht origin/main" else "origin/main nicht abrufbar, verglichen mit dem zuletzt geholten Stand"
    }

    private fun differing(main: Path): List<String> =
        (
            git.ok(main, "diff", "--name-only", "origin/main", "--", *CHECKED) + "\n" +
                git.ok(main, "ls-files", "--others", "--exclude-standard", "--", *CHECKED)
        ).lines()
            .filter { it.isNotBlank() }

    /** Abkürzungen und verbotene Wörter der Begriffe aus `rules/vocabulary.yaml`. Fehlt die Datei oder ist sie kaputt, bricht `find` ab. */
    private fun synonyms(main: Path): List<Synonym> {
        val file = main.resolve(VOCABULARY)
        require(Files.isRegularFile(file)) { "find: $VOCABULARY fehlt in $main" }
        return try {
            Vocabulary.read(file).synonyms.map { Synonym(it.first, it.second) }
        } catch (e: JacksonException) {
            throw IllegalArgumentException("find: $VOCABULARY nicht lesbar: ${shown(e.originalMessage.lineSequence().first())}", e)
        }
    }

    private companion object {
        const val MAX_SHOWN = 5
        const val VOCABULARY = "rules/vocabulary.yaml"
        val CHECKED = arrayOf("data", VOCABULARY)
    }
}
