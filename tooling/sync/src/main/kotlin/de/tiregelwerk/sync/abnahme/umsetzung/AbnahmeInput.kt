package de.tiregelwerk.sync.abnahme.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.review.umsetzung.ReviewFiles
import de.tiregelwerk.sync.review.umsetzung.ReviewInput
import java.nio.file.Files
import java.nio.file.Path

/**
 * Eingabe der `abnahme` (`agent-input --agent abnahme`): schreibt die drei Diffs nach `runs/<id>/abnahme/`, damit die
 * Hauptsitzung sie weder lesen noch in den Auftrag kopieren muss. PR-Text und Gate-Ergebnisse kennt nur die Hauptsitzung
 * (kein `gh` hier); sie liegen dort schon, sonst bricht der Befehl ab.
 */
internal object AbnahmeInput {
    const val DIR = "abnahme"
    const val PR_TEXT = "pr-text.md"
    const val GATES = "gates.txt"

    /** Ein ganzer Commit-Hash: kein Ref, kein Schalter für `git diff`. */
    private val COMMIT = Regex("[0-9a-f]{40}")

    fun write(
        root: Path,
        runId: String,
        runner: Runner,
        base: String,
    ): List<String> {
        ReviewInput.requireBase(base)
        val dir = RunFiles.runDir(root, runId)
        val stand = required(dir.resolve(ReviewFiles.STAND), "Schritt review bzw. Skill-Schritt 2 zuerst")
        val commit = Files.readString(required(dir.resolve(ReviewFiles.COMMIT), "Schritt review bzw. Skill-Schritt 2 zuerst")).trim()
        require(COMMIT.matches(commit)) { "${ReviewFiles.COMMIT}: kein Commit (40 Hexzeichen) in $dir" }
        val pr = RunFiles.reading(ReviewFiles.STAND) { RunFiles.yaml.readTree(stand.toFile()) }["pr"]
        require(pr != null && pr.isInt && pr.asInt() >= 1) { "${ReviewFiles.STAND}: pr fehlt oder ist keine Zahl" }
        val list = required(root.resolve("review/${pr.asInt()}.yaml"), "Befundliste fehlt")
        val out = dir.resolve(DIR)
        val hint = "die Hauptsitzung legt PR-Text und Gate-Ergebnisse dort ab"
        val prText = required(out.resolve(PR_TEXT), hint)
        val gates = required(out.resolve(GATES), hint)

        val git = Git(runner, "agent-input")
        val head = git.ok(root, "rev-parse", "HEAD")
        val step4 = out.resolve("step4.diff")
        val fix = out.resolve("fix.diff")
        val whole = out.resolve("full.diff")
        // `--no-index` endet mit 1, wenn die Dateien sich unterscheiden: das ist der Normalfall.
        val texts =
            listOf(
                diff(git, root, 0..1, "--no-index", "--", "$stand", "$list"),
                diff(git, root, 0..0, "$commit..HEAD"),
                diff(git, root, 0..0, "$base...HEAD"),
            )
        listOf(step4, fix, whole).zip(texts).forEach { (file, text) -> Files.writeString(file, text) }
        return listOf(
            "PR: ${pr.asInt()}",
            "Basis: $base",
            "Stand: $head",
            "Review-Commit: $commit",
            "PR-Text: $prText",
            "Gate-Ergebnisse: $gates",
            "Befundliste: $list",
            "Review-Stand: $stand",
            "Vergleich nach Schritt 4: $step4",
            "Diff der Fix-Commits: $fix",
            "Gesamter Diff: $whole",
        )
    }

    private fun required(
        file: Path,
        hint: String,
    ) = file.also { require(Files.isRegularFile(it)) { "agent-input: ${it.fileName} fehlt in ${it.parent} ($hint)" } }

    private fun diff(
        git: Git,
        root: Path,
        exits: IntRange,
        vararg args: String,
    ): String {
        val all = arrayOf("diff", "--no-ext-diff", "--no-textconv") + args
        val r = git.call(root, *all)
        require(r.exit in exits) { "agent-input: git ${all.joinToString(" ")} in $root fehlgeschlagen: ${r.err.trim()}" }
        return r.out
    }
}
