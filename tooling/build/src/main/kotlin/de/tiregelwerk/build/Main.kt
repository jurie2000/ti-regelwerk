package de.tiregelwerk.build

import de.tiregelwerk.validate.Severity
import de.tiregelwerk.validate.Validator
import java.io.PrintStream
import java.nio.file.Path
import kotlin.system.exitProcess

/** Validiert [root] und schreibt bei Erfolg SQLite, JSON und Site-Dateien nach `site/v/<version>/`; Rückgabe 1 bei Validierungsfehlern. */
fun run(
    args: Array<String>,
    out: PrintStream = System.out,
): Int {
    // `--previous <pfad>`: Vorversion für changes.json (`v/<version>`- oder Site-Ordner), Standard: bisherige Versionen in site/.
    val prevIdx = args.indexOf("--previous")
    val previous = args.getOrNull(prevIdx + 1)?.takeIf { prevIdx >= 0 }?.let { Path.of(it) }
    val root = Path.of(args.filterIndexed { i, _ -> prevIdx < 0 || (i != prevIdx && i != prevIdx + 1) }.firstOrNull() ?: ".")
    val findings = Validator.validate(root)
    findings.forEach { out.println(it) }
    if (findings.any { it.severity == Severity.ERROR }) {
        out.println("Build abgebrochen: Validierung fehlgeschlagen.")
        return 1
    }
    return try {
        val site = root.resolve("site")
        val dir = SqliteBuilder.build(root, site)
        SiteBuilder.build(root, site, dir, previous)
        out.println("Geschrieben: $dir")
        0
    } catch (e: IllegalArgumentException) {
        out.println("Build abgebrochen: ${e.message}")
        1
    }
}

fun main(args: Array<String>): Unit = exitProcess(run(args))
