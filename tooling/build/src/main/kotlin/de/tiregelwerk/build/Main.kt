package de.tiregelwerk.build

import de.tiregelwerk.validate.Severity
import de.tiregelwerk.validate.Validator
import java.io.PrintStream
import java.nio.file.Path
import kotlin.system.exitProcess

/** Validiert [root] und schreibt bei Erfolg die SQLite-Dateien nach `site/v/<version>/`; Rückgabe 1 bei Validierungsfehlern. */
fun run(
    args: Array<String>,
    out: PrintStream = System.out,
): Int {
    val root = Path.of(args.firstOrNull() ?: ".")
    val findings = Validator.validate(root)
    findings.forEach { out.println(it) }
    if (findings.any { it.severity == Severity.ERROR }) {
        out.println("Build abgebrochen: Validierung fehlgeschlagen.")
        return 1
    }
    return try {
        out.println("Geschrieben: ${SqliteBuilder.build(root, root.resolve("site"))}")
        0
    } catch (e: IllegalArgumentException) {
        out.println("Build abgebrochen: ${e.message}")
        1
    }
}

fun main(args: Array<String>): Unit = exitProcess(run(args))
