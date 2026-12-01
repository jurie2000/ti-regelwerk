package de.tiregelwerk.gates

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import de.tiregelwerk.build.SqliteBuilder
import de.tiregelwerk.mcp.Tools
import de.tiregelwerk.mcp.localSource
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.io.path.copyTo
import kotlin.io.path.relativeTo
import kotlin.io.path.walk

/**
 * Benchmark (docs/002-review.md, 6.3): SQLite-Build über die Fixtures und die fünf MCP-Tools. Ergebnis je Messung:
 * kürzeste Zeit je Aufruf in Millisekunden (Störungen auf geteilten Runnern machen Messungen nur langsamer). Jede Runde läuft so oft, dass sie mindestens [MIN_BATCH_MS] dauert,
 * damit kurze Aufrufe nicht im Rauschen der Uhr untergehen.
 */
object Bench {
    private const val MIN_BATCH_MS = 100L
    private const val ROUNDS = 7
    private val fixtures = Path.of("tooling/model/src/test/resources/fixtures")

    fun run(
        args: List<String>,
        out: PrintStream,
    ): Int {
        val target = Path.of(option(args, "--out", "build/bench.json"))
        val results = measureAll(Path.of(option(args, "--fixtures", fixtures.toString())))
        Files.createDirectories(target.toAbsolutePath().parent)
        jacksonObjectMapper().writerWithDefaultPrettyPrinter().writeValue(target.toFile(), results)
        results.forEach { (name, ms) -> out.println("%-14s %10.4f ms".format(name, ms)) }
        out.println("Geschrieben: $target")
        return 0
    }

    fun measureAll(fixtures: Path): Map<String, Double> {
        val root = copy(fixtures)
        val build =
            measure {
                val site = Files.createTempDirectory("bench-site")
                SqliteBuilder.build(root, site)
                site.toFile().deleteRecursively()
            }
        val db = SqliteBuilder.build(root, Files.createTempDirectory("bench-site")).resolve("ti.sqlite")
        val tools = Tools(localSource(db), LocalDate.parse("2026-11-28"))
        return linkedMapOf(
            "build" to build,
            "search" to measure { tools.search("Karte") },
            "get" to measure { tools.get("bsp-terminal") },
            "getFlow" to measure { tools.getFlow("bsp-karte-lesen") },
            "neighbors" to measure { tools.neighbors("bsp-terminal") },
            "changesSince" to measure { tools.changesSince("2026.12.0") },
        )
    }

    /** Kürzeste Zeit je Aufruf in ms über [ROUNDS] Runden; die erste Kalibrierrunde wärmt die JIT an. */
    fun measure(
        minBatchMs: Long = MIN_BATCH_MS,
        rounds: Int = ROUNDS,
        op: () -> Any?,
    ): Double {
        var calls = 1
        while (batch(calls, op) < minBatchMs * 1_000_000) calls *= 2
        return List(rounds) { batch(calls, op).toDouble() / calls / 1_000_000 }.min()
    }

    private fun batch(
        calls: Int,
        op: () -> Any?,
    ): Long {
        val start = System.nanoTime()
        repeat(calls) { op() }
        return System.nanoTime() - start
    }

    private fun copy(from: Path): Path {
        val root = Files.createTempDirectory("bench-repo")
        from.walk().filter { Files.isRegularFile(it) }.forEach {
            val target = root.resolve(it.relativeTo(from).toString())
            Files.createDirectories(target.parent)
            it.copyTo(target)
        }
        return root
    }

    fun read(file: Path): Map<String, Double> = jacksonObjectMapper().readValue(file.toFile())
}
