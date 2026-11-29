package de.tiregelwerk.sync

import java.io.IOException
import java.io.PrintStream
import java.nio.file.Path
import kotlin.system.exitProcess

private const val USAGE =
    "Aufruf: run-state --run <id> --step <id> --status <wert> [--note <text>] [--pr <url>] [--auftrag <text>] [--root <pfad>]"
private val REQUIRED = listOf("run", "step", "status")
private val KNOWN = REQUIRED + listOf("note", "pr", "auftrag", "root")

fun main(args: Array<String>) {
    exitProcess(run(args.toList(), System.out, System.err))
}

/** Exit-Codes: 0 ok, 1 ungültige Eingabe, 2 falscher Aufruf, 3 Lese-/Schreibfehler. */
internal fun run(
    args: List<String>,
    out: PrintStream,
    err: PrintStream,
): Int {
    if (args.firstOrNull() != "run-state") return usage(err, "Unbekannter Befehl")
    val opts = parseOptions(args.drop(1)).getOrElse { return usage(err, it.message) }
    REQUIRED.firstOrNull { it !in opts }?.let { return usage(err, "--$it fehlt") }
    return try {
        val state =
            RunStateStore(Path.of(opts["root"] ?: ".")).update(
                runId = opts.getValue("run"),
                step = opts.getValue("step"),
                status = opts.getValue("status"),
                note = opts["note"],
                pr = opts["pr"],
                auftrag = opts["auftrag"] ?: "",
            )
        out.println("${state.runId}: ${state.status}")
        0
    } catch (e: IllegalArgumentException) {
        err.println(e.message)
        1
    } catch (e: IOException) {
        err.println("Lesen/Schreiben fehlgeschlagen (state.json defekt?): ${e.message}")
        3
    }
}

private fun usage(
    err: PrintStream,
    reason: String?,
): Int {
    err.println("$reason\n$USAGE")
    return 2
}

/** Paare `--name wert`; unbekannte oder doppelte Namen und Werte, die mit `--` beginnen, sind Fehler. */
internal fun parseOptions(args: List<String>): Result<Map<String, String>> =
    runCatching {
        require(args.size % 2 == 0) { "Option ohne Wert: ${args.last()}" }
        val result = mutableMapOf<String, String>()
        args.chunked(2).forEach { (name, value) ->
            require(name.startsWith("--") && name.removePrefix("--") in KNOWN) { "Unbekannte Option: $name" }
            require(!value.startsWith("--")) { "Wert fehlt für $name" }
            require(result.put(name.removePrefix("--"), value) == null) { "Option doppelt: $name" }
        }
        result
    }
