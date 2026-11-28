package de.tiregelwerk.validate

import java.io.PrintStream
import java.nio.file.Path
import kotlin.system.exitProcess

/** Gibt je Meldung eine Zeile aus; Rückgabe 1 bei Fehlern, sonst 0 (Hinweise zählen nicht). */
fun run(
    args: Array<String>,
    out: PrintStream = System.out,
): Int {
    val findings = Validator.validate(Path.of(args.firstOrNull() ?: "."))
    findings.forEach { out.println(it) }
    return if (findings.any { it.severity == Severity.ERROR }) 1 else 0
}

fun main(args: Array<String>): Unit = exitProcess(run(args))
