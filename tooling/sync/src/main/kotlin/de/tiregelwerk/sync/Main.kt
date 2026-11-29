package de.tiregelwerk.sync

import java.nio.file.Path
import kotlin.system.exitProcess

private const val USAGE =
    "Aufruf: run-state --run <id> --step <id> --status <wert> [--note <text>] [--pr <url>] [--auftrag <text>] [--root <pfad>]"

fun main(args: Array<String>) {
    if (args.firstOrNull() != "run-state") {
        System.err.println(USAGE)
        exitProcess(2)
    }
    try {
        val opts = parseOptions(args.drop(1))
        val state =
            RunStateStore(Path.of(opts["root"] ?: ".")).update(
                runId = opts.getValue("run"),
                step = opts.getValue("step"),
                status = opts.getValue("status"),
                note = opts["note"],
                pr = opts["pr"],
                auftrag = opts["auftrag"] ?: "",
            )
        println("${state.runId}: ${state.status}")
    } catch (e: NoSuchElementException) {
        System.err.println("Pflichtoption fehlt: ${e.message}\n$USAGE")
        exitProcess(2)
    } catch (e: IllegalArgumentException) {
        System.err.println(e.message)
        exitProcess(1)
    }
}

private fun parseOptions(args: List<String>): Map<String, String> {
    require(args.size % 2 == 0 && args.chunked(2).all { it[0].startsWith("--") }) { USAGE }
    return args.chunked(2).associate { it[0].removePrefix("--") to it[1] }
}
