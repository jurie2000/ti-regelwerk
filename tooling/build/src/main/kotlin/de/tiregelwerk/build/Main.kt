package de.tiregelwerk.build

import de.tiregelwerk.validate.Severity
import de.tiregelwerk.validate.Validator
import java.io.PrintStream
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlin.system.exitProcess

private val valueOptions = setOf("--previous", "--version", "--date")

/**
 * Validiert [root] und schreibt bei Erfolg SQLite, JSON und Site-Dateien nach `site/v/<version>/`; Rückgabe 1 bei Fehlern.
 *
 * - `--previous <pfad>`: Vorversion für changes.json (`v/<version>`- oder Site-Ordner), Standard: bisherige Versionen in site/.
 * - `--version <v>`, `--date <JJJJ-MM-TT>`: ersetzen Version und Datum aus `data/meta.yaml` (Release-Workflow).
 * - `--site-only`: nur versions.json, latest/, schema/, llms.txt und index.html aus den vorhandenen `site/v/` schreiben.
 */
fun run(
    args: Array<String>,
    out: PrintStream = System.out,
): Int {
    val opts = mutableMapOf<String, String>()
    val rest = mutableListOf<String>()
    var i = 0
    while (i < args.size) {
        when (val a = args[i]) {
            in valueOptions -> {
                opts[a] = args.getOrNull(i + 1) ?: return usage(out, "$a ohne Wert")
                i++
            }
            "--site-only" -> opts[a] = ""
            else -> rest += a
        }
        i++
    }
    val root = Path.of(rest.firstOrNull() ?: ".")
    val site = root.resolve("site")
    return try {
        if ("--site-only" in opts) {
            SiteBuilder.writeSiteFiles(root, site)
            out.println("Geschrieben: Site-Dateien in $site")
            return 0
        }
        val date = opts["--date"]?.let(LocalDate::parse)
        val findings = Validator.validate(root)
        findings.forEach { out.println(it) }
        if (findings.any { it.severity == Severity.ERROR }) {
            out.println("Build abgebrochen: Validierung fehlgeschlagen.")
            return 1
        }
        val dir = SqliteBuilder.build(root, site, opts["--version"], date)
        SiteBuilder.build(root, site, dir, opts["--previous"]?.let { Path.of(it) })
        out.println("Geschrieben: $dir")
        0
    } catch (e: IllegalArgumentException) {
        out.println("Build abgebrochen: ${e.message}")
        1
    } catch (e: DateTimeParseException) {
        usage(out, "--date erwartet JJJJ-MM-TT: ${e.parsedString}")
    } catch (e: NoSuchFileException) {
        out.println("Build abgebrochen: ${e.file} fehlt")
        1
    }
}

private fun usage(
    out: PrintStream,
    msg: String,
): Int {
    out.println("Build abgebrochen: $msg")
    return 1
}

fun main(args: Array<String>): Unit = exitProcess(run(args))
