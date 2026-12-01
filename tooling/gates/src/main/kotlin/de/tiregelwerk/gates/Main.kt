package de.tiregelwerk.gates

import java.io.PrintStream
import kotlin.system.exitProcess

/** Rückgabe 0 = Gate grün, 1 = Gate rot, 2 = falscher Aufruf. */
fun run(
    args: Array<String>,
    out: PrintStream = System.out,
): Int {
    val rest = args.drop(1)
    return when (args.firstOrNull()) {
        "coverage" -> DiffCoverage.run(rest, out)
        "bench" -> Bench.run(rest, out)
        "bench-compare" -> BenchCompare.run(rest, out)
        else -> {
            out.println(
                "Aufruf: coverage --base <ref> --report <xml> [--min 80] | bench [--out <json>] | bench-compare <basis> <aktuell> [--limit 20]",
            )
            2
        }
    }
}

/** Wert nach [name] in [args], sonst [default]. */
internal fun option(
    args: List<String>,
    name: String,
    default: String,
): String = args.indexOf(name).takeIf { it >= 0 }?.let { args.getOrNull(it + 1) } ?: default

fun main(args: Array<String>): Unit = exitProcess(run(args))
