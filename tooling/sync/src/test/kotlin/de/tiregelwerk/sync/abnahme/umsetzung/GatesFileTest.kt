package de.tiregelwerk.sync.abnahme.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.ProcResult
import de.tiregelwerk.sync.gemeinsam.umsetzung.Runner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readLines
import kotlin.io.path.readText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GatesFileTest {
    @TempDir
    lateinit var root: Path

    private val head = "d".repeat(40)
    private val calls = mutableListOf<List<String>>()
    private val gatesFile get() = root.resolve("runs/r1/abnahme/gates.txt")

    /** Git antwortet mit sauberem Baum und [head]; Gradle-Aufrufe liefert [gradle] je Aufruf. */
    private fun runner(
        dirty: String = "",
        dataDiff: String = "",
        gradle: (List<String>) -> ProcResult = { ProcResult(0, "", "") },
    ) = Runner { _, cmd ->
        calls += cmd
        when {
            cmd[0] == "git" && cmd[1] == "status" -> ProcResult(0, dirty, "")
            cmd[0] == "git" && cmd[1] == "rev-parse" -> ProcResult(0, "$head\n", "")
            cmd[0] == "git" && cmd[1] == "diff" -> ProcResult(0, dataDiff, "")
            else -> gradle(cmd)
        }
    }

    @Test
    fun `alle Gates grün, erste Zeile nennt HEAD, die Abdeckung steht dabei`() {
        root.resolve("runs/r1").createDirectories()
        val red =
            GatesFile.run(
                root,
                "r1",
                "origin/main",
                runner { cmd ->
                    ProcResult(
                        0,
                        if (":tooling:gates:coverage" in
                            cmd
                        ) {
                            "Abdeckung geänderter Code: 5/5 Zeilen (100.0 %), Grenze 80.0 %\n"
                        } else {
                            ""
                        },
                        "",
                    )
                },
            )
        assertEquals(emptyList(), red)
        val lines = gatesFile.readLines()
        assertEquals("Stand HEAD $head", lines.first())
        assertContains(lines, "./gradlew check koverXmlReport: grün")
        assertContains(
            lines,
            "./gradlew :tooling:gates:coverage -Pbase=origin/main: grün, Abdeckung geänderter Code: 5/5 Zeilen (100.0 %), Grenze 80.0 %",
        )
        assertContains(lines, "./gradlew :tooling:validate:run --args=\". --base origin/main\": grün")
        assertContains(lines, "Datenlint: nicht betroffen, der PR ändert nichts in data/")
        assertContains(lines, "Benchmark: CI-Job validate, nicht lokal")
        val gradle = calls.filter { it[0] == "./gradlew" }
        assertEquals(3, gradle.size)
        assertTrue(gradle.all { "--offline" in it })
        assertContains(gradle[1], "-Pbase=origin/main")
        assertContains(gradle[2], "--args=. --base origin/main")
    }

    @Test
    fun `ein rotes Gate steht mit Exit und letzten Zeilen in der Datei, die übrigen laufen weiter`() {
        root.resolve("runs/r1").createDirectories()
        val red =
            GatesFile.run(
                root,
                "r1",
                "origin/main",
                runner { cmd ->
                    if (cmd.contains("check")) ProcResult(1, "", "a\nb\nc\nd\ne\nf\ng\n") else ProcResult(0, "", "")
                },
            )
        assertEquals(listOf("./gradlew check koverXmlReport"), red)
        val text = gatesFile.readText()
        assertContains(text, "./gradlew check koverXmlReport: rot (Exit 1)")
        assertContains(text, "  g")
        assertFalse("  a\n" in text, "nur die letzten fünf Zeilen")
        assertContains(text, "./gradlew :tooling:validate:run --args=\". --base origin/main\": grün")
    }

    @Test
    fun `Datenlint nennt, ob data geändert ist, ein Aufruf der nicht startet ist rot`() {
        root.resolve("runs/r1").createDirectories()
        val red =
            GatesFile.run(
                root,
                "r1",
                "origin/main",
                runner(dataDiff = "data/facts/x.yaml\n") { cmd ->
                    if (":tooling:gates:coverage" in cmd) throw IOException("gradlew fehlt") else ProcResult(0, "", "")
                },
            )
        assertEquals(listOf("./gradlew :tooling:gates:coverage -Pbase=origin/main"), red)
        assertContains(gatesFile.readText(), "rot (Exit -1)")
        assertContains(gatesFile.readText(), "gradlew fehlt")
        assertContains(gatesFile.readLines(), "Datenlint: Teil des Validators (data/ geändert), Ergebnis wie dort")
    }

    @Test
    fun `uncommittete Änderungen, ungültige Basis und fehlender Lauf brechen ab, ohne Gates zu starten`() {
        root.resolve("runs/r1").createDirectories()
        assertContains(
            assertThrows<IllegalArgumentException> { GatesFile.run(root, "r1", "origin/main", runner(dirty = " M x\n")) }.message!!,
            "uncommittete Änderungen",
        )
        listOf("--x", "a..b", "").forEach { base ->
            assertContains(assertThrows<IllegalArgumentException> { GatesFile.run(root, "r1", base, runner()) }.message!!, "--base")
        }
        assertContains(
            assertThrows<IllegalArgumentException> { GatesFile.run(root, "fehlt", "origin/main", runner()) }.message!!,
            "Lauf fehlt",
        )
        assertTrue(calls.none { it[0] == "./gradlew" })
    }
}
