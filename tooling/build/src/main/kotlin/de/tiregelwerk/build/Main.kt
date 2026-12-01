package de.tiregelwerk.build

import de.tiregelwerk.validate.Severity
import de.tiregelwerk.validate.Validator
import java.io.PrintStream
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlin.system.exitProcess

/**
 * Argumente von `tooling:build`:
 * - `--previous <pfad>`: Vorversion für changes.json (`v/<version>`- oder Site-Ordner), Standard: bisherige Versionen in site/.
 * - `--version <v>`, `--date <JJJJ-MM-TT>`: ersetzen Version und Datum aus `data/meta.yaml` (Release-Workflow).
 * - `--site-only`: nur versions.json, latest/, schema/, llms.txt und index.html aus den vorhandenen `site/v/` schreiben.
 */
private data class BuildArgs(
    val root: Path,
    val previous: Path? = null,
    val version: String? = null,
    val date: LocalDate? = null,
    val siteOnly: Boolean = false,
)

/** Validiert [args] und baut; Rückgabe 1 bei Fehlern mit Meldung „Build abgebrochen: …“. */
fun run(
    args: Array<String>,
    out: PrintStream = System.out,
): Int =
    try {
        val a = parseArgs(args)
        if (a.siteOnly) writeSiteOnly(a, out) else buildVersion(a, out)
    } catch (e: IllegalArgumentException) {
        abort(out, e.message ?: "ungültige Eingabe")
    } catch (e: DateTimeParseException) {
        abort(out, "--date erwartet JJJJ-MM-TT: ${e.parsedString}")
    } catch (e: NoSuchFileException) {
        abort(out, "${e.file} fehlt")
    }

private fun parseArgs(args: Array<String>): BuildArgs {
    var a = BuildArgs(Path.of("."))
    var root: String? = null
    val it = args.iterator()
    for (arg in it) {
        fun value() = if (it.hasNext()) it.next() else throw IllegalArgumentException("$arg ohne Wert")
        when (arg) {
            "--previous" -> a = a.copy(previous = Path.of(value()))
            "--version" -> a = a.copy(version = value())
            "--date" -> a = a.copy(date = LocalDate.parse(value()))
            "--site-only" -> a = a.copy(siteOnly = true)
            else -> {
                require(!arg.startsWith("--")) { "unbekannte Option $arg" }
                root = root ?: arg
            }
        }
    }
    return a.copy(root = Path.of(root ?: "."))
}

private fun writeSiteOnly(
    a: BuildArgs,
    out: PrintStream,
): Int {
    val site = a.root.resolve("site")
    SiteBuilder.writeSiteFiles(a.root, site)
    out.println("Geschrieben: Site-Dateien in $site")
    return 0
}

private fun buildVersion(
    a: BuildArgs,
    out: PrintStream,
): Int {
    val findings = Validator.validate(a.root)
    findings.forEach { out.println(it) }
    if (findings.any { it.severity == Severity.ERROR }) return abort(out, "Validierung fehlgeschlagen.")
    val site = a.root.resolve("site")
    val dir = SqliteBuilder.build(a.root, site, version = a.version, date = a.date)
    SiteBuilder.build(a.root, site, dir, a.previous)
    out.println("Geschrieben: $dir")
    return 0
}

private fun abort(
    out: PrintStream,
    reason: String,
): Int {
    out.println("Build abgebrochen: $reason")
    return 1
}

fun main(args: Array<String>): Unit = exitProcess(run(args))
