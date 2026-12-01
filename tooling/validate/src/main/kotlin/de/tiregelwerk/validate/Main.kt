package de.tiregelwerk.validate

import java.io.PrintStream
import java.nio.file.Path
import kotlin.system.exitProcess

/** Gibt je Meldung eine Zeile aus; Rückgabe 1 bei Fehlern, sonst 0 (Hinweise zählen nicht). */
fun run(
    args: Array<String>,
    out: PrintStream = System.out,
): Int {
    val list = args.toList()
    val base = list.indexOf("--base").takeIf { it >= 0 }?.let { list.getOrNull(it + 1) }
    val root = Path.of(list.filterIndexed { i, a -> !a.startsWith("--") && (i == 0 || list[i - 1] != "--base") }.firstOrNull() ?: ".")
    // Datenlint nur, wo Regeln liegen (Repo); Test-Bäume ohne `rules/` prüft nur der Validator.
    val lint = if (root.resolve("rules/vocabulary.yaml").toFile().exists()) DataLint.check(root) else emptyList()
    val findings = Validator.validate(root) + lint + Review.check(root) + (base?.let { PrMode.check(root, it) } ?: emptyList())
    findings.forEach { out.println(it) }
    return if (findings.any { it.severity == Severity.ERROR }) 1 else 0
}

fun main(args: Array<String>): Unit = exitProcess(run(args))
