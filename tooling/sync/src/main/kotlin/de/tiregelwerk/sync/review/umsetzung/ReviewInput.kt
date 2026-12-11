package de.tiregelwerk.sync.review.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import java.nio.file.Files
import java.nio.file.Path

/**
 * Eingabe des `pruefer` (`agent-input --agent pruefer`): `review-input.yaml` mit PR-Nummer aus `state.json`, Art aus dem
 * Modus des Auftrags und den gegenüber [DEFAULT_BASE] (oder `--base`) geänderten, noch vorhandenen Dateien unter `data/`. Gelöschte
 * Dateien fehlen: Ein Archiv-Befehl verschiebt sie nach `archive/`, dort gibt es nichts zu prüfen.
 */
internal object ReviewInput {
    const val DEFAULT_BASE = "origin/main"

    /** Ein Git-Ref ohne führenden Bindestrich (kein Schalter für `git diff`) und ohne `..` (kein eigener Bereich). */
    private val BASE = Regex("[A-Za-z0-9][A-Za-z0-9._/-]{0,100}")
    private val PR_NUMBER = Regex("https://github\\.com/[\\w.-]+/[\\w.-]+/pull/(\\d+)")

    fun write(
        root: Path,
        runId: String,
        runner: Runner,
        base: String = DEFAULT_BASE,
    ): Path {
        requireBase(base)
        val dir = RunFiles.runDir(root, runId)
        val mode = RunFiles.mode(RunFiles.auftrag(dir.resolve(RunFiles.AUFTRAG)))
        val changed =
            Git(runner, "agent-input")
                .ok(root, "diff", "--name-only", "--diff-filter=d", "$base...HEAD", "--", "data/")
                .lines()
                .filter { it.isNotBlank() }
                .sorted()
        require(changed.isNotEmpty()) { "agent-input: kein geänderter Eintrag in data/ gegenüber $base, nichts zu prüfen" }
        return dir.resolve(ReviewFiles.INPUT).also {
            RunFiles.writeYaml(it, mapOf("pr" to pr(dir), "art" to mode, "changed" to changed))
        }
    }

    fun requireBase(base: String) =
        require(BASE.matches(base) && ".." !in base) { "agent-input: --base ist kein einfacher Git-Ref (ist: ${base.take(40)})" }

    /** PR-Nummer aus `state.json` des Laufs; vor dem Schritt `pr` gibt es keine. */
    fun pr(dir: Path): Int {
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
}
