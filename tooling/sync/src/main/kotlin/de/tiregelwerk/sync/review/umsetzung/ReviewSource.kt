package de.tiregelwerk.sync.review.umsetzung

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.model.EntryFields
import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import de.tiregelwerk.validate.PrMode
import java.nio.file.Path

/** Einträge einer Datei auf der Basis und im Kopfstand, nach ID. */
internal class FileState(
    val file: String,
    val added: Boolean,
    val before: Map<String, JsonNode>,
    val after: Map<String, JsonNode>,
) {
    /** Neue und geänderte Einträge. */
    val touched = after.filter { (id, node) -> before[id] != node }

    /** Einträge der Basis, die im Kopfstand fehlen. */
    val missing = before.keys - after.keys

    fun under(prefix: String) = file.startsWith(prefix)
}

/**
 * Liest ausschließlich aus git: den Stand der Basis (`git show <merge-base>:<pfad>`), den Kopfstand (`git show HEAD:<pfad>`)
 * und die Dateiliste des PR (ohne Umbenennungserkennung: eine Umbenennung ist eine gelöschte und eine neue Datei).
 */
internal class ReviewSource(
    private val root: Path,
    private val git: Git,
    private val base: String,
) {
    private val mergeBase = git.ok(root, "merge-base", base, "HEAD")
    private val baseLabel = "der Basis $base"
    private val models = mutableMapOf<String, List<JsonNode>>()

    /** Art der Änderung (`A`, `M`, `D`) je Pfad unter `data/` und `archive/`. */
    private val status: Map<String, Char> by lazy {
        git
            .ok(
                root,
                *ReviewFiles.GIT_PLAIN,
                "diff",
                "--name-status",
                "--no-renames",
                "$base...HEAD",
                "--",
                ReviewFiles.DATA,
                ReviewFiles.ARCHIVE,
            ).lines()
            .filter { it.isNotBlank() }
            .associate { it.substringAfter('\t') to it[0] }
    }

    fun state(file: String): FileState {
        val added = status[file] == 'A'
        val before = if (added) emptyMap() else entries(file, baseLabel, show(mergeBase, baseLabel, file))
        return FileState(file, added, before, entries(file, "HEAD", show("HEAD", "HEAD", file)))
    }

    /**
     * Gelöschte Dateien unter `data/`. Eine Datei, die im selben Diff als `archive/<Jahr>/<Rest>` neu ist, hat der
     * Archiv-Befehl verschoben; sie zählt nicht.
     */
    fun removed(): List<String> {
        val archived = status.filter { it.value == 'A' && it.key.startsWith(ReviewFiles.ARCHIVE) }.keys
        return status
            .filter { it.value == 'D' && it.key.startsWith(ReviewFiles.DATA) }
            .keys
            .filter { gone ->
                archived.none {
                    it.removePrefix(ReviewFiles.ARCHIVE).substringAfter('/') ==
                        gone.removePrefix(ReviewFiles.DATA)
                }
            }.sorted()
    }

    /** IDs der Modell-Einträge, die [fact] nennen, auf der Basis und im Kopfstand zusammen. */
    fun dependents(fact: String): List<String> =
        (modelAt(mergeBase, baseLabel) + modelAt("HEAD", "HEAD"))
            .filter { fact in EntryFields.basedOnIds(it) }
            .map { it.path("id").asText() }
            .distinct()
            .sorted()

    private fun modelAt(
        rev: String,
        label: String,
    ) = models.getOrPut(rev) {
        git
            .ok(root, *ReviewFiles.GIT_PLAIN, "ls-tree", "-r", "--name-only", rev, "--", ReviewFiles.MODEL)
            .lines()
            .filter { it.endsWith(".yaml") }
            .flatMap { entries(it, label, show(rev, label, it)).values }
    }

    private fun show(
        rev: String,
        label: String,
        file: String,
    ) = try {
        git.ok(root, "show", "$rev:$file")
    } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException("agent-input: $file auf $label nicht lesbar: ${e.message}", e)
    }

    private fun entries(
        file: String,
        label: String,
        text: String,
    ) = try {
        PrMode.entries(text)
    } catch (e: JsonProcessingException) {
        throw IllegalArgumentException("agent-input: $file auf $label ist kein gültiges YAML: ${e.originalMessage}", e)
    }
}
