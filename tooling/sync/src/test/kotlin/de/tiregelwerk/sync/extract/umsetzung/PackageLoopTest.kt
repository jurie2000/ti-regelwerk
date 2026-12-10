package de.tiregelwerk.sync.extract.umsetzung

import de.tiregelwerk.sync.ablauf.pruefung.CheckStep
import de.tiregelwerk.sync.ablauf.pruefung.RunCheck
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.propose.umsetzung.AssignIds
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Paket-Schleife mit zwei Paketen: Paket 1 = Abschnitte 2.1 und 2.2, Paket 2 = Abschnitt 3 der Quelle gemSpec_KT. */
class PackageLoopTest {
    @TempDir
    lateinit var root: Path

    private val dir get() = root.resolve("runs/r1")

    private fun write(
        rel: String,
        text: String,
    ) = dir.resolve(rel).also { it.parent.createDirectories() }.writeText(text.trimIndent() + "\n")

    @org.junit.jupiter.api.BeforeEach
    fun fixture() {
        write(
            "sources.yaml",
            """
            sources:
              - {id: gemSpec_KT, url: "https://gemspec.gematik.de/x/", resolvedUrl: "https://gemspec.gematik.de/x/", newVersion: "1.0", retrieved: "2026-12-07", status: neu}
            """,
        )
        write(
            "text/gemSpec_KT/toc.yaml",
            """
            source: gemSpec_KT
            sections:
              - {number: "2.1", title: Pairing, chars: 10, file: "2.1.txt", requirements: 2}
              - {number: "2.2", title: Kanal, chars: 10, file: "2.2.txt", requirements: 1}
              - {number: "3", title: Betrieb, chars: 10, file: "3.txt", requirements: 1}
            """,
        )
        write(
            "text/gemSpec_KT/requirements.yaml",
            """
            source: gemSpec_KT
            requirements:
              - {id: A_1, section: "2.1", title: Eins}
              - {id: A_2, section: "2.1", title: Zwei}
              - {id: A_4, section: "2.2", title: Vier}
              - {id: A_5, section: "3", title: Fünf}
            """,
        )
        write("text/gemSpec_KT/2.1.txt", "A_1 - Eins\nEin Gerät MUSS A tun.\nA_2 - Zwei\nEin Gerät SOLL B tun.")
        write("text/gemSpec_KT/2.2.txt", "A_4 - Vier\nText vier.")
        write("text/gemSpec_KT/3.txt", "A_5 - Fünf\nEin Gerät MUSS C tun.")
        write(
            "packages.yaml",
            """
            keywords: [x]
            packages:
              - {number: 1, sections: [{source: gemSpec_KT, section: "2.1"}, {source: gemSpec_KT, section: "2.2"}]}
              - {number: 2, sections: [{source: gemSpec_KT, section: "3"}]}
            """,
        )
    }

    private fun package1() {
        write("extract-input.yaml", "package: 1\npackages: 2\nsections: []")
        write(
            "candidates.yaml",
            """
            - {id: K-001, source: gemSpec_KT, section: "2.1", quote: "MUSS A tun", statement: x, note: null}
            - {id: K-002, source: gemSpec_KT, section: "2.1", quote: "SOLL B tun", statement: y, note: null}
            """,
        )
        write(
            "coverage.yaml",
            "read:\n  - {source: gemSpec_KT, section: \"2.1\"}\n  - {source: gemSpec_KT, section: \"2.2\"}\nrejected:\n  - {id: A_4, reason: \"Hinweis ohne Aussage\"}",
        )
        write("located.yaml", "results:\n  - {candidate: K-001, status: gefunden}\n  - {candidate: K-002, status: gefunden}")
        write(
            "verified.yaml",
            "- {candidate: K-001, verdict: belegt, reason: ok, counterChecks: [], questions: []}\n- {candidate: K-002, verdict: belegt, reason: ok, counterChecks: [], questions: []}",
        )
    }

    private fun package2() {
        write("extract-input.yaml", "package: 2\npackages: 2\nsections: []")
        write("candidates.yaml", "- {id: K-003, source: gemSpec_KT, section: \"3\", quote: \"MUSS C tun\", statement: z, note: null}")
        write("coverage.yaml", "read:\n  - {source: gemSpec_KT, section: \"3\"}\nrejected: []")
        write("located.yaml", "results:\n  - {candidate: K-003, status: gefunden}")
        write("verified.yaml", "- {candidate: K-003, verdict: belegt, reason: ok, counterChecks: [], questions: []}")
    }

    @Test
    fun `close legt ein Paket ab, status nennt offene Pakete und die nächste ID`() {
        assertEquals("Pakete: 2, abgeschlossen: keine, offen: 1, 2, nächste Kandidaten-ID: K-001", PackageLoop.status(dir))
        package1()
        assertEquals(2, PackageLoop.close(root, "r1", 1))
        listOf("candidates.yaml", "coverage.yaml", "located.yaml", "verified.yaml").forEach {
            assertTrue(dir.resolve("pakete/1/$it").exists(), it)
            assertFalse(dir.resolve(it).exists(), "$it liegt nicht mehr im Lauf")
        }
        assertEquals("Pakete: 2, abgeschlossen: 1, offen: 2, nächste Kandidaten-ID: K-003", PackageLoop.status(dir))
    }

    @Test
    fun `close lehnt falsches, doppeltes und unfertiges Paket ab`() {
        package1()
        assertContains(assertThrows<IllegalArgumentException> { PackageLoop.close(root, "r1", 2) }.message!!, "gehört zu Paket 1")
        assertContains(assertThrows<IllegalArgumentException> { PackageLoop.close(root, "r1", 3) }.message!!, "Paket 3 gibt es nicht")
        dir.resolve("verified.yaml").toFile().delete()
        assertContains(assertThrows<IllegalArgumentException> { PackageLoop.close(root, "r1", 1) }.message!!, "verified.yaml fehlt")
        write("verified.yaml", "[]")
        PackageLoop.close(root, "r1", 1)
        package1()
        assertEquals("Paket 1 ist schon abgeschlossen", assertThrows<IllegalArgumentException> { PackageLoop.close(root, "r1", 1) }.message)
    }

    @Test
    fun `ein Paket ohne Kandidaten braucht weder Fundstellen noch Urteile`() {
        write("extract-input.yaml", "package: 1\npackages: 2\nsections: []")
        write("candidates.yaml", "[]")
        write("coverage.yaml", "read:\n  - {source: gemSpec_KT, section: \"2.2\"}\nrejected:\n  - {id: A_4, reason: \"Hinweis\"}")
        assertEquals(0, PackageLoop.close(root, "r1", 1))
    }

    @Test
    fun `collect führt alle Pakete zusammen, vorher sind offene Pakete ein Fehler`() {
        package1()
        PackageLoop.close(root, "r1", 1)
        assertContains(assertThrows<IllegalArgumentException> { PackageLoop.collect(root, "r1") }.message!!, "Pakete offen: 2")
        package2()
        PackageLoop.close(root, "r1", 2)
        val r = PackageLoop.collect(root, "r1")
        assertEquals(CollectResult(3, 2), r)
        val candidates = RunFiles.yaml.readTree(dir.resolve("candidates.yaml").toFile())
        assertEquals(listOf("K-001", "K-002", "K-003"), candidates.map { it["id"].asText() })
        assertEquals(3, RunFiles.yaml.readTree(dir.resolve("verified.yaml").toFile()).size())
        assertEquals(3, RunFiles.yaml.readTree(dir.resolve("located.yaml").toFile())["results"].size())
        assertEquals(3, RunFiles.yaml.readTree(dir.resolve("coverage.yaml").toFile())["read"].size())
        assertTrue(dir.resolve("coverage-result.yaml").exists())
        RunCheck.requireValid(root, "r1", CheckStep.EXTRACT)
    }

    @Test
    fun `eine schon vergebene Kandidaten-ID im nächsten Paket meldet extract-Prüfung`() {
        package1()
        PackageLoop.close(root, "r1", 1)
        write("extract-input.yaml", "package: 2\npackages: 2\nsections: []")
        write("candidates.yaml", "- {id: K-002, source: gemSpec_KT, section: \"3\", quote: \"MUSS C tun\", statement: z, note: null}")
        write("coverage.yaml", "read:\n  - {source: gemSpec_KT, section: \"3\"}\nrejected: []")
        val e = assertThrows<IllegalArgumentException> { RunCheck.requireValid(root, "r1", CheckStep.EXTRACT) }
        assertContains(e.message!!, "schon vergeben (erste freie ID K-003)")
    }

    @Test
    fun `ein Paket außerhalb des eigenen meldet extract-Prüfung weiter, solange Pakete offen sind`() {
        package1()
        write("coverage.yaml", "read:\n  - {source: gemSpec_KT, section: \"3\"}\nrejected: []")
        val e = assertThrows<IllegalArgumentException> { RunCheck.requireValid(root, "r1", CheckStep.EXTRACT) }
        assertContains(e.message!!, "gehört zu Paket 2, nicht zu Paket 1")
    }

    @Test
    fun `reset verwirft die Dateien des unfertigen Pakets`() {
        package1()
        assertEquals(
            listOf("candidates.yaml", "located.yaml", "verified.yaml", "coverage.yaml").toSet(),
            PackageLoop.reset(root, "r1").toSet(),
        )
        assertFalse(dir.resolve("candidates.yaml").exists())
        assertEquals(emptyList(), PackageLoop.reset(root, "r1"))
    }

    @Test
    fun `assign-ids wartet auf alle Pakete`() {
        package1()
        PackageLoop.close(root, "r1", 1)
        assertContains(assertThrows<IllegalArgumentException> { AssignIds.run(root, "r1") }.message!!, "Pakete offen: 2")
    }

    @Test
    fun `ohne packages yaml gibt es keine offenen Pakete und keine Zusammenführung`() {
        dir.resolve("packages.yaml").toFile().delete()
        assertEquals(emptyList(), PackageLoop.open(dir))
        assertFalse(PackageLoop.merged(dir))
        assertContains(assertThrows<IllegalArgumentException> { PackageLoop.status(dir) }.message!!, "packages.yaml fehlt")
        assertContains(assertThrows<IllegalArgumentException> { PackageLoop.collect(root, "r1") }.message!!, "packages.yaml fehlt")
    }

    @Test
    fun `die Werkzeuge package-status, -close, -collect und -reset sind am Aufruf erreichbar`() {
        package1()
        val ok = java.io.ByteArrayOutputStream()
        val err = java.io.ByteArrayOutputStream()

        fun call(vararg a: String) =
            de.tiregelwerk.sync.run(a.toList() + listOf("--root", root.toString()), java.io.PrintStream(ok), java.io.PrintStream(err))
        assertEquals(0, call("package-status", "--run", "r1"))
        assertEquals(0, call("package-close", "--run", "r1", "--paket", "1"))
        assertEquals(1, call("package-close", "--run", "r1", "--paket", "x"))
        assertEquals(1, call("package-collect", "--run", "r1"))
        package2()
        assertEquals(0, call("package-close", "--run", "r1", "--paket", "2"))
        assertEquals(0, call("package-collect", "--run", "r1"))
        assertEquals(0, call("package-reset", "--run", "r1"))
        assertContains(ok.toString(), "Paket 1 abgeschlossen: 2 Kandidaten")
        assertContains(ok.toString(), "2 Pakete zusammengeführt: 3 Kandidaten")
        assertContains(ok.toString(), "verworfen: ")
    }
}
