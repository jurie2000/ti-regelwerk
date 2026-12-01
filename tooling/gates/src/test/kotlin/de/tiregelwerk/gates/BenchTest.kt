package de.tiregelwerk.gates

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BenchTest {
    private val fixtures = Path.of("../model/src/test/resources/fixtures").toAbsolutePath().normalize()

    private fun json(values: Map<String, Double>): Path =
        Files.createTempFile("bench", ".json").also { jacksonObjectMapper().writeValue(it.toFile(), values) }

    private fun compare(vararg args: String): Pair<Int, String> {
        val out = ByteArrayOutputStream()
        return BenchCompare.run(args.toList(), PrintStream(out)) to out.toString()
    }

    @Test
    fun `red gate names the measurement and uses the given limit`() {
        val base = json(mapOf("get" to 10.0)).toString()
        val pr = json(mapOf("get" to 12.5)).toString()
        val (code, text) = compare(base, pr, "--limit", "20")
        assertEquals(1, code, text)
        assertTrue("Langsamer als erlaubt (> 20.0 %): get" in text, text)
        assertEquals(0, compare(base, pr, "--limit", "30").first, "höheres Limit macht das Gate grün")
    }

    @Test
    fun `measure calls the operation once for calibration and then once per round`() {
        var calls = 0
        val ms = Bench.measure(minBatchMs = 0, rounds = 3) { calls++ }
        assertEquals(4, calls, "1 Kalibrierung + 3 Runden")
        assertTrue(ms >= 0.0)
    }

    @Test
    fun `limit is a strict upper bound`() {
        val rows =
            BenchCompare.compare(
                mapOf("a" to 10.0, "b" to 10.0, "c" to 10.0),
                mapOf(
                    "a" to 12.0,
                    "b" to 12.1,
                    "c" to 5.0,
                    "neu" to 99.0,
                ),
            )
        assertEquals(listOf("b"), BenchCompare.regressions(rows, 20.0).map { it.name })
        assertEquals(null, rows.single { it.name == "neu" }.change)
    }

    @Test
    fun `several runs per side count with their fastest value`() {
        val main = listOf(json(mapOf("build" to 10.0)), json(mapOf("build" to 14.0)))
        val pr = listOf(json(mapOf("build" to 13.0)), json(mapOf("build" to 11.5)))
        assertEquals(mapOf("build" to 10.0), BenchCompare.fastest(main))
        // 11.5 gegen 10.0 = +15 %: grün, obwohl einzelne Läufe (13.0 gegen 10.0) über 20 % lägen
        val (code, text) = compare(main.joinToString(","), pr.joinToString(","))
        assertEquals(0, code, text)
        // eine fehlende Basisdatei unter mehreren wird übersprungen
        assertEquals(0, compare("gibt-es-nicht.json," + main[0], pr.joinToString(",")).first)
        assertEquals(1, compare(main[0].toString(), json(mapOf("build" to 12.5)).toString()).first)
    }

    @Test
    fun `equal results and missing baseline are green`() {
        val same = json(mapOf("build" to 5.0, "search" to 0.2))
        assertEquals(0, compare(same.toString(), same.toString()).first)
        val (code, text) = compare("gibt-es-nicht.json", same.toString())
        assertEquals(0, code)
        assertTrue("Vergleich entfällt" in text)
        assertEquals(2, compare(same.toString()).first)
    }

    @Test
    fun `bench measures build and the five tools`() {
        val out = Files.createTempDirectory("bench").resolve("bench.json")
        assertEquals(
            0,
            run(arrayOf("bench", "--out", out.toString(), "--fixtures", fixtures.toString()), PrintStream(ByteArrayOutputStream())),
        )
        val result = Bench.read(out)
        assertEquals(listOf("build", "search", "get", "getFlow", "neighbors", "changesSince"), result.keys.toList())
        assertTrue(result.values.all { it > 0 })
    }

    @Test
    fun `unknown command`() = assertEquals(2, run(arrayOf("nichts"), PrintStream(ByteArrayOutputStream())))
}
