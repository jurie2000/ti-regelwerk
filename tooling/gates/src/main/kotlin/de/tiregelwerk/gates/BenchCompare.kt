package de.tiregelwerk.gates

import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/** Gate „Laufzeit nicht schlechter als 20 %“ (docs/002-review.md, 3.1): vergleicht zwei Ergebnisse von [Bench]. */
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
            out.println("Aufruf: bench-compare <basis.json> <aktuell.json> [--limit 20]")
            return 2
        }
        val (baseline, current) = files.map { Path.of(it) }
        if (!Files.exists(baseline)) {
            out.println("Keine Basis ($baseline): main hat noch keinen Benchmark, Vergleich entfällt.")
            return 0
        }
        val limit = option(args, "--limit", "20").toDouble()
        val rows = compare(Bench.read(baseline), Bench.read(current))
        rows.forEach { r ->
            val change = r.change?.let { "%+.1f %%".format(it) } ?: "neu"
            out.println("%-14s %10s → %10.4f ms  %s".format(r.name, r.baseline?.let { "%.4f".format(it) } ?: "–", r.current, change))
        }
        val slower = regressions(rows, limit)
        slower.forEach { out.println("Langsamer als erlaubt (> $limit %): ${it.name}") }
        return if (slower.isEmpty()) 0 else 1
    }

    fun compare(
        baseline: Map<String, Double>,
        current: Map<String, Double>,
    ): List<Row> = current.map { (name, ms) -> Row(name, baseline[name], ms) }

    fun regressions(
        rows: List<Row>,
        limit: Double,
    ): List<Row> = rows.filter { (it.change ?: 0.0) > limit + 1e-9 } // Rundung: genau an der Grenze ist erlaubt
}
