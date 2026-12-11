package de.tiregelwerk.sync.review.umsetzung

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.pruefung.requireCheck
import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.review.pruefung.REVIEW_ANSWER
import de.tiregelwerk.sync.review.pruefung.REVIEW_INPUT
import de.tiregelwerk.sync.review.pruefung.ROWS_BY_SIGHT
import de.tiregelwerk.sync.review.pruefung.review
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Ergebnis von `review-list`: die Befundliste und ihre Kopie als Fixpunkt für den Vergleich nach dem Fix. */
internal data class ReviewListResult(
    val list: Path,
    val copy: Path,
    val findings: Int,
)

/**
 * Eingabe und Ergebnis des Schritts `review` (Agent `pruefer`, Skill `review-ablauf`): [input] schreibt
 * `review-input.yaml` mit PR-Nummer, Art und den geänderten Dateien unter `data/`; [list] macht aus der geprüften
 * Antwort die Befundliste `review/<pr>.yaml` samt Kopie `runs/<id>/review-stand.yaml`.
 */
internal object ReviewList {
    const val COPY = "review-stand.yaml"
    private val PR_NUMBER = Regex("https://github\\.com/[\\w.-]+/[\\w.-]+/pull/(\\d+)")

    fun input(
        root: Path,
        runId: String,
        runner: Runner,
    ): Path {
        val dir = RunFiles.runDir(root, runId)
        val mode = RunFiles.mode(RunFiles.auftrag(dir.resolve(RunFiles.AUFTRAG)))
        val changed =
            Git(runner, "agent-input")
                .ok(root, "diff", "--name-only", "origin/main...HEAD", "--", "data/")
                .lines()
                .filter { it.isNotBlank() }
                .sorted()
        require(changed.isNotEmpty()) { "agent-input: kein geänderter Eintrag in data/ gegenüber origin/main, nichts zu prüfen" }
        return dir.resolve(REVIEW_INPUT).also {
            RunFiles.writeYaml(it, mapOf("pr" to pr(dir), "art" to mode, "changed" to changed))
        }
    }

    /** PR-Nummer aus `state.json`; vor dem Schritt `pr` gibt es keine. */
    private fun pr(dir: Path): Int {
        val state = dir.resolve("state.json")
        require(Files.isRegularFile(state)) { "state.json fehlt in $dir" }
        val url = RunFiles.reading("state.json") { RunFiles.json.readTree(state.toFile()) }.str("pr")
        return requireNotNull(
            url?.let {
                PR_NUMBER
                    .matchEntire(it)
                    ?.groupValues
                    ?.get(1)
                    ?.toIntOrNull()
            },
        ) {
            "state.json: pr fehlt (Schritt pr zuerst, dann review)"
        }
    }

    fun list(
        root: Path,
        runId: String,
    ): ReviewListResult {
        requireCheck(root, runId) { review() }
        val dir = RunFiles.runDir(root, runId)
        val input = RunFiles.yaml.readTree(dir.resolve(REVIEW_INPUT).toFile())
        val answer = RunFiles.yaml.readTree(dir.resolve(REVIEW_ANSWER).toFile())
        val pr = input["pr"].asInt()
        val findings = answer.list("befunde")
        val list =
            mapOf(
                "pr" to pr,
                "typ" to "daten",
                "art" to input.str("art"),
                "sichten" to sights(answer, findings),
                "befunde" to findings.map { f -> findingFields(f) },
            )
        val target = root.resolve("review/$pr.yaml").also { Files.createDirectories(it.parent) }
        // `nachweis: null` muss in der Datei stehen (Schema), `RunFiles.yaml` lässt Nullwerte weg.
        RunFiles.yaml
            .copy()
            .setSerializationInclusion(JsonInclude.Include.ALWAYS)
            .writeValue(target.toFile(), list)
        val copy = dir.resolve(COPY)
        Files.copy(target, copy, StandardCopyOption.REPLACE_EXISTING)
        return ReviewListResult(target, copy, findings.size)
    }

    private fun findingFields(f: JsonNode) =
        linkedMapOf(
            "id" to f.str("id"),
            "sicht" to f.str("sicht"),
            "schwere" to f.str("schwere"),
            "ort" to f.str("ort"),
            "regel" to f.str("regel"),
            "befund" to f.str("befund"),
            "fix" to f.str("fix"),
            "status" to "offen",
            "nachweis" to null,
        )

    /** Eine Sicht ist `geprueft`, wenn eine Zeile von ihr für irgendeinen Eintrag nicht `nicht betroffen` ist. */
    private fun sights(
        answer: JsonNode,
        findings: List<JsonNode>,
    ): List<Map<String, String>> {
        val answers = answer.list("checkliste").map { it["antworten"] }
        return ROWS_BY_SIGHT.map { (sight, rows) ->
            val touched = answers.any { a -> rows.any { a[it.toString()].asText() != "nicht betroffen" } }
            if (touched || findings.any { it.str("sicht") == sight }) {
                mapOf("sicht" to sight, "ergebnis" to "geprueft")
            } else {
                mapOf("sicht" to sight, "ergebnis" to "nicht-betroffen", "grund" to "alle Zeilen für alle Einträge nicht betroffen")
            }
        }
    }
}
