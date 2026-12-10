package de.tiregelwerk.validate

import java.io.PrintStream
import java.nio.file.Path
import java.time.LocalDate
import kotlin.system.exitProcess

/** Alle Prüfungen für [root]; der PR-Modus (`git`) läuft nur mit [base]. */
fun findings(
    root: Path,
    base: String? = null,
    schemaDir: Path = root.resolve("schema"),
    today: LocalDate = LocalDate.now(),
): List<Finding> {
    // Datenlint nur, wo Regeln liegen (Repo); Test-Bäume ohne `rules/` prüft nur der Validator.
    val lint = if (root.resolve("rules/vocabulary.yaml").toFile().exists()) DataLint.check(root) else emptyList()
    return Validator.validate(root, schemaDir, today) + lint + Review.check(root) + (base?.let { PrMode.check(root, it) } ?: emptyList())
}

/** Gibt je Meldung eine Zeile aus; Rückgabe 1 bei Fehlern, sonst 0 (Hinweise zählen nicht). */
fun run(
    args: Array<String>,
    out: PrintStream = System.out,
): Int {
    val list = args.toList()
    val base = list.indexOf("--base").takeIf { it >= 0 }?.let { list.getOrNull(it + 1) }
    val root = Path.of(list.filterIndexed { i, a -> !a.startsWith("--") && (i == 0 || list[i - 1] != "--base") }.firstOrNull() ?: ".")
    val findings =
        try {
            findings(root, base)
        } catch (e: IllegalStateException) {
            // `git` im PR-Modus schlug fehl (unbekannter Stand, kein Repo): eine Meldung statt eines Stacktrace.
            listOf(Finding(root.toString(), "--base", e.message ?: "git fehlgeschlagen"))
        }
    findings.forEach { out.println(it) }
    return if (findings.any { it.severity == Severity.ERROR }) 1 else 0
}

fun main(args: Array<String>): Unit = exitProcess(run(args))
