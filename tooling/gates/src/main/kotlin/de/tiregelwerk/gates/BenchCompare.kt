package de.tiregelwerk.gates

import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * Gate „Laufzeit nicht schlechter als 20 %“ (docs/002-review.md, 3.1): vergleicht Ergebnisse von [Bench]. Je Seite dürfen
 * mehrere Läufe kommagetrennt angegeben werden; je Messung zählt das Minimum über alle Läufe.
 */
object BenchCompare {
    data class Row(
        val name: String,
        val baseline: Double?,
        val current: Double,
    ) {
        /** Änderung in Prozent, positiv = langsamer; null, wenn die Messung neu ist. */
        val change get() = baseline?.let { (current - it) / it * 100 }
    }

    fun run(
        args: List<String>,
        out: PrintStream,
    ): Int {
        val files = args.takeWhile { !it.startsWith("--") }
        if (files.size != 2) {
            out.println("Aufruf: bench-compare <basis.json>[,<basis2.json>…] <aktuell.json>[,…] [--limit 20]")
            return 2
        }
        val (baseline, current) = files.map { list -> list.split(',').filter { it.isNotBlank() }.map { Path.of(it) } }
        if (baseline.none { Files.exists(it) }) {
            out.println("Keine Basis (${baseline.joinToString()}): main hat noch keinen Benchmark, Vergleich entfällt.")
            return 0
        }
        val limit = option(args, "--limit", "20").toDouble()
        val rows = compare(fastest(baseline.filter { Files.exists(it) }), fastest(current))
        rows.forEach { r ->
            val change = r.change?.let { "%+.1f %%".format(it) } ?: "neu"
            out.println("%-14s %10s → %10.4f ms  %s".format(r.name, r.baseline?.let { "%.4f".format(it) } ?: "–", r.current, change))
        }
        val slower = regressions(rows, limit)
        slower.forEach { out.println("Langsamer als erlaubt (> $limit %): ${it.name}") }
        return if (slower.isEmpty()) 0 else 1
    }

    /** Je Messung die kürzeste Zeit über alle Läufe. */
    fun fastest(runs: List<Path>): Map<String, Double> =
        runs
            .map { Bench.read(it) }
            .flatMap { it.entries }
            .groupBy({ it.key }, { it.value })
            .mapValues { it.value.min() }

    fun compare(
        baseline: Map<String, Double>,
        current: Map<String, Double>,
    ): List<Row> = current.map { (name, ms) -> Row(name, baseline[name], ms) }

    fun regressions(
        rows: List<Row>,
        limit: Double,
    ): List<Row> = rows.filter { (it.change ?: 0.0) > limit + 1e-9 } // Rundung: genau an der Grenze ist erlaubt
}
