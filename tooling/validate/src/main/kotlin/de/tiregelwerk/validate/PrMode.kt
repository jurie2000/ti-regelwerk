package de.tiregelwerk.validate

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.model.CatalogLoader
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.relativeTo

/** Ein `git`-Aufruf des PR-Modus ist fehlgeschlagen (unbekannter Stand, kein Repo). */
class GitException(
    message: String,
) : IllegalStateException(message)

/** Prüfung 9 mit Git (5.4): geänderte und neue Dateien gegen den Stand von `base` (`git show <ref>:<pfad>`). */
object PrMode {
    fun check(
        root: Path,
        base: String,
    ): List<Finding> {
        val mergeBase = git(root, "merge-base", base, "HEAD").trim()
        // Neue, noch nicht angelegte Dateien (Entwurf vor dem Commit) zeigt `git diff` nicht, `ls-files --others` schon.
        val changed =
            (
                git(root, "diff", "--name-only", "--diff-filter=AM", mergeBase, "--", "data", "archive").lines() +
                    git(root, "ls-files", "--others", "--exclude-standard", "--full-name", "--", "data", "archive").lines()
            ).filter { it.endsWith(".yaml") && !it.endsWith("meta.yaml") }.distinct()
        val out = mutableListOf<Finding>()
        val bumped = mutableSetOf<String>()
        val types = mutableMapOf<String, String>()
        val correctedFacts = mutableListOf<Pair<String, String>>()
        val newFacts = mutableListOf<Triple<String, String, String>>()
        for (file in changed) {
            val old = runCatching { entries(git(root, "show", "$mergeBase:$file")) }.getOrDefault(emptyMap())
            for ((id, node) in entries(Files.readString(root.resolve(file)))) {
                val before = old[id]
                if (before == null) {
                    if (id.startsWith("F-")) newFacts += Triple(id, file, node.path("lastChange").path("type").asText())
                    continue
                }
                if (before == node) continue
                if (node.path("revision").asInt(0) <= before.path("revision").asInt(0)) {
                    out += Finding(file, "revision", "Eintrag $id geändert, aber revision nicht erhöht")
                    continue
                }
                bumped += id
                val type = node.path("lastChange").path("type").asText()
                if (type == "spec" || type == "korrektur") types.putIfAbsent(type, file)
                if (type == "korrektur" && id.startsWith("F-")) correctedFacts += id to file
            }
        }
        if (types.size > 1) {
            out +=
                Finding(types.getValue("korrektur"), "lastChange", "PR mischt spec und korrektur (spec z. B. in ${types.getValue("spec")})")
        }
        val prType = types.keys.singleOrNull()
        for ((id, file, type) in newFacts.filter { prType != null && it.third != prType }) {
            out += Finding(file, "lastChange", "Neuer Fakt $id hat den Typ $type, der PR ändert Einträge mit dem Typ $prType")
        }
        for ((fact, _) in correctedFacts) {
            for ((file, id) in basedOnFact(root, fact).filterNot { it.second in bumped }) {
                out +=
                    Finding(
                        file,
                        "basedOn",
                        "Hinweis: Fakt $fact wurde korrigiert, Eintrag $id prüfen (revision erhöhen oder unter „Geprüft, unverändert“ nennen)",
                        Severity.HINT,
                    )
            }
        }
        return out
    }

    /** Einträge einer Datei nach ID: eine Liste (Fakten) oder ein einzelner Eintrag (Modell, Quelle). */
    fun entries(text: String): Map<String, JsonNode> {
        val root = CatalogLoader.yaml.readTree(text)
        return (if (root.isArray) root.toList() else listOf(root)).associateBy { it.path("id").asText() }
    }

    /** Alle Fakten, die ein Eintrag nennt: sein `basedOn`, das der älteren Stände (`previous`) und das der Schritte eines Ablaufs. */
    fun basedOnIds(node: JsonNode): List<String> =
        (
            node.path("basedOn").toList() + node.path("previous").flatMap { it.path("basedOn") } +
                node.path("steps").flatMap { it.path("basedOn") }
        ).map { it.asText() }

    private fun basedOnFact(
        root: Path,
        fact: String,
    ): List<Pair<String, String>> {
        val dir = root.resolve("data/model")
        if (!dir.isDirectory()) return emptyList()
        return Files.walk(dir).use { s ->
            s.filter { it.extension == "yaml" }.toList().flatMap { p ->
                val node = CatalogLoader.yaml.readTree(p.toFile())
                if (fact in basedOnIds(node)) {
                    listOf(p.relativeTo(root).toString() to node.path("id").asText())
                } else {
                    emptyList()
                }
            }
        }
    }

    private fun git(
        root: Path,
        vararg args: String,
    ): String {
        val p = ProcessBuilder("git", "-C", root.toString(), *args).redirectErrorStream(false).start()
        val text = p.inputStream.bufferedReader().readText()
        if (p.waitFor() !=
            0
        ) {
            throw GitException("git ${args.joinToString(" ")} schlug fehl: ${p.errorStream.bufferedReader().readText().trim()}")
        }
        return text
    }
}
