package de.tiregelwerk.sync.abnahme.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.Git
import de.tiregelwerk.sync.gemeinsam.umsetzung.Refs
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import de.tiregelwerk.sync.review.umsetzung.ReviewFiles
import java.nio.file.Files
import java.nio.file.Path

/**
 * Eingabe der `abnahme` (`agent-input --agent abnahme`): schreibt die drei Diffs nach `runs/<id>/abnahme/`, damit die
 * Hauptsitzung sie weder lesen noch in den Auftrag kopieren muss. PR-Text und Gate-Ergebnisse schreiben `pr-text` und `gates`
 * (bei den Hand-Fällen die Hauptsitzung, kein `gh` hier); sie liegen dort schon, sonst bricht der Befehl ab.
 */
internal object AbnahmeInput {
    const val DIR = "abnahme"
    const val PR_TEXT = "pr-text.md"
    const val GATES = "gates.txt"
    const val STEP4_DIFF = "step4.diff"
    const val FIX_DIFF = "fix.diff"
    const val FULL_DIFF = "full.diff"

    /** So viele Zeichen des Standes HEAD muss die erste Zeile von `gates.txt` nennen. */
    private const val SHORT_HASH = 7

    /** Anfang der ersten Zeile von `gates.txt`, die `gates` schreibt; danach folgt der volle Hash. */
    const val HEAD_LINE_PREFIX = "Stand HEAD "

    /** Nennt die erste Zeile von `gates.txt` den Stand [head]? Eine Prüfung für `agent-input`, ein Test für `gates`. */
    fun namesHead(
        firstLine: String,
        head: String,
    ) = head.take(SHORT_HASH) in firstLine

    fun write(
        root: Path,
        runId: String,
        runner: Runner,
        base: String,
    ): List<String> {
        Refs.requireBase(base)
        val dir = RunFiles.runDir(root, runId)
        val stand = required(dir.resolve(ReviewFiles.STAND), "Schritt review bzw. Skill-Schritt 2 zuerst")
        val noCommit = "review-list bzw. review-init --pr <pr> ausführen (die Datei wird nie von Hand angelegt)"
        val commit = Files.readString(required(dir.resolve(ReviewFiles.COMMIT), noCommit)).trim()
        require(ReviewFiles.HASH.matches(commit)) { "${ReviewFiles.COMMIT}: kein Commit (40 oder 64 Hexzeichen, eine Zeile) in $dir" }
        val pr = RunFiles.reading(ReviewFiles.STAND) { RunFiles.yaml.readTree(stand.toFile()) }["pr"]
        require(pr != null && pr.isInt && pr.asInt() >= 1) { "${ReviewFiles.STAND}: pr fehlt oder ist keine Zahl" }
        val list = required(root.resolve("review/${pr.asInt()}.yaml"), "Befundliste fehlt")
        val listed = RunFiles.reading(list.fileName.toString()) { RunFiles.yaml.readTree(list.toFile()) }["pr"]
        require(listed != null && listed.isInt && listed.asInt() == pr.asInt()) {
            "${list.fileName}: pr weicht von ${ReviewFiles.STAND} ab (${pr.asInt()}): falsche Liste?"
        }
        val out = dir.resolve(DIR)
        val hint = "erst gates --run $runId, dann pr-text --run $runId; bei den Hand-Fällen schreibt die Hauptsitzung pr-text.md selbst"
        val prText = required(out.resolve(PR_TEXT), hint)
        val gates = required(out.resolve(GATES), hint)
        require(Files.readString(prText).isNotBlank()) { "agent-input: $PR_TEXT in $out ist leer" }
        val gateLines = Files.readAllLines(gates)
        require(gateLines.any { it.isNotBlank() }) { "agent-input: $GATES in $out ist leer" }

        val git = Git(runner, "agent-input")
        val head = git.ok(root, "rev-parse", "HEAD")
        val short = head.take(SHORT_HASH)
        require(namesHead(gateLines.first(), head)) {
            "agent-input: $GATES nennt den Stand $short nicht in der ersten Zeile: nach dem Fix neu schreiben"
        }
        val step4 = out.resolve(STEP4_DIFF)
        val fix = out.resolve(FIX_DIFF)
        val whole = out.resolve(FULL_DIFF)
        val ancestor = git.call(root, "merge-base", "--is-ancestor", commit, "HEAD")
        require(ancestor.exit != 1) { "agent-input: ${ReviewFiles.COMMIT}: $commit ist kein Vorfahre von HEAD ($short) in $dir" }
        require(ancestor.exit == 0) {
            "agent-input: ${ReviewFiles.COMMIT}: git merge-base --is-ancestor in $root fehlgeschlagen: ${ancestor.err.trim()}"
        }
        // Der Agent darf nie Diffs eines früheren Laufs lesen, auch nicht, wenn ein git-Aufruf unten scheitert.
        listOf(step4, fix, whole).forEach { Files.deleteIfExists(it) }
        // `--no-index` endet mit 1, wenn die Dateien sich unterscheiden: das ist der Normalfall.
        val texts =
            listOf(
                diff(git, root, 0..1, "--no-index", "--", "$stand", "$list"),
                diff(git, root, 0..0, "$commit..HEAD", "--"),
                diff(git, root, 0..0, "$base...HEAD", "--"),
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
        val all = arrayOf(*ReviewFiles.GIT_PLAIN, "diff", "--no-ext-diff", "--no-textconv", "--no-color", *args)
        val r = git.call(root, *all)
        require(r.exit in exits) { "agent-input: git ${all.joinToString(" ")} in $root fehlgeschlagen: ${r.err.trim()}" }
        return r.out
    }
}
