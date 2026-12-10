package de.tiregelwerk.sync.ablauf.umsetzung

import de.tiregelwerk.sync.ablauf.pruefung.CheckStep
import de.tiregelwerk.sync.ablauf.pruefung.RunCheck
import de.tiregelwerk.sync.extract.umsetzung.PackageState
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.propose.umsetzung.AssignIds
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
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

    private fun failure(block: () -> Unit) = assertThrows<IllegalArgumentException> { block() }.message!!

    @BeforeEach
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
            "read:\n  - {source: gemSpec_KT, section: \"2.1\"}\n  - {source: gemSpec_KT, section: \"2.2\"}\n" +
                "rejected:\n  - {id: A_4, reason: \"Hinweis ohne Aussage\"}",
        )
        write("coverage-result.yaml", "sources: []\nviolations: []")
        write("located.yaml", "results:\n  - {candidate: K-001, status: gefunden}\n  - {candidate: K-002, status: gefunden}")
        write(
            "verified.yaml",
            "- {candidate: K-001, verdict: belegt, reason: ok, counterChecks: [], questions: []}\n" +
                "- {candidate: K-002, verdict: belegt, reason: ok, counterChecks: [], questions: []}",
        )
    }

    private fun package2() {
        write("extract-input.yaml", "package: 2\npackages: 2\nsections: []")
        write("candidates.yaml", "- {id: K-003, source: gemSpec_KT, section: \"3\", quote: \"MUSS C tun\", statement: z, note: null}")
        write("coverage.yaml", "read:\n  - {source: gemSpec_KT, section: \"3\"}\nrejected: []")
        write("coverage-result.yaml", "sources: []\nviolations: []")
        write("located.yaml", "results:\n  - {candidate: K-003, status: gefunden}")
        write("verified.yaml", "- {candidate: K-003, verdict: belegt, reason: ok, counterChecks: [], questions: []}")
    }

    private fun bothClosed() {
        package1()
        PackageLoop.close(root, "r1", 1)
        package2()
        PackageLoop.close(root, "r1", 2)
    }

    @Test
    fun `close legt ein Paket ab, status nennt offene Pakete und die nächste ID`() {
        assertEquals("Pakete: 2, abgeschlossen: keine, offen: 1, 2, nächste Kandidaten-ID: K-001", PackageLoop.status(dir))
        package1()
        assertEquals(2, PackageLoop.close(root, "r1", 1))
        listOf("candidates.yaml", "coverage.yaml", "coverage-result.yaml", "located.yaml", "verified.yaml").forEach {
            assertTrue(dir.resolve("pakete/1/$it").exists(), it)
            assertFalse(dir.resolve(it).exists(), "$it liegt nicht mehr im Lauf")
        }
        assertFalse(dir.resolve("pakete/.1.tmp").exists(), "kein Rest des Arbeitsordners")
        assertEquals("Pakete: 2, abgeschlossen: 1, offen: 2, nächste Kandidaten-ID: K-003", PackageLoop.status(dir))
    }

    @Test
    fun `close lehnt falsches, doppeltes und nicht vorhandenes Paket ab`() {
        package1()
        assertContains(failure { PackageLoop.close(root, "r1", 2) }, "gehört zu Paket 1")
        assertContains(failure { PackageLoop.close(root, "r1", 3) }, "Paket 3 gibt es nicht")
        PackageLoop.close(root, "r1", 1)
        package1()
        assertEquals("Paket 1 ist schon abgeschlossen", failure { PackageLoop.close(root, "r1", 1) })
    }

    @Test
    fun `close nennt fehlende Eingaben mit Datei`() {
        package1()
        dir.resolve("extract-input.yaml").deleteExisting()
        assertContains(failure { PackageLoop.close(root, "r1", 1) }, "extract-input.yaml fehlt")
        write("extract-input.yaml", "package: 1\npackages: 2\nsections: []")
        listOf("coverage-result.yaml", "coverage.yaml", "candidates.yaml").forEach {
            dir.resolve(it).deleteExisting()
            assertContains(failure { PackageLoop.close(root, "r1", 1) }, "$it fehlt")
        }
        dir.resolve("packages.yaml").deleteExisting()
        assertContains(failure { PackageLoop.close(root, "r1", 1) }, "packages.yaml fehlt")
    }

    @Test
    fun `close verlangt Fundstelle und Urteil für jeden Kandidaten`() {
        package1()
        write("verified.yaml", "- {candidate: K-001, verdict: belegt, reason: ok, counterChecks: [], questions: []}")
        assertContains(failure { PackageLoop.close(root, "r1", 1) }, "Kandidaten ohne Fundstelle oder Urteil: K-002")
        dir.resolve("verified.yaml").deleteExisting()
        assertContains(failure { PackageLoop.close(root, "r1", 1) }, "verified.yaml fehlt")
        assertFalse(dir.resolve("pakete").exists(), "ein abgelehntes close legt nichts an")
    }

    @Test
    fun `ein Paket ohne Kandidaten braucht weder Fundstellen noch Urteile`() {
        write("extract-input.yaml", "package: 1\npackages: 2\nsections: []")
        write("candidates.yaml", "[]")
        write("coverage.yaml", "read:\n  - {source: gemSpec_KT, section: \"2.2\"}\nrejected:\n  - {id: A_4, reason: \"Hinweis\"}")
        write("coverage-result.yaml", "sources: []\nviolations: []")
        assertEquals(0, PackageLoop.close(root, "r1", 1))
    }

    @Test
    fun `closed zählt nur Ordner mit kanonischer Nummer`() {
        package1()
        PackageLoop.close(root, "r1", 1)
        dir.resolve("pakete/abc").createDirectories()
        dir.resolve("pakete/007").createDirectories()
        dir.resolve("pakete/.2.tmp").createDirectories()
        dir.resolve("pakete/2").writeText("Datei, kein Ordner")
        assertEquals(listOf(1), PackageState.closed(dir))
        assertEquals(listOf(2), PackageState.open(dir), "007 und abc sind keine Pakete, 2 ist nur eine Datei")
    }

    @Test
    fun `nextId liest nur K-IDs und kennt vier Stellen`() {
        assertEquals("K-001", PackageState.nextId(dir))
        write("pakete/1/candidates.yaml", "- {id: X-1}\n- {source: s}")
        assertEquals("K-001", PackageState.nextId(dir))
        write("pakete/2/candidates.yaml", "- {id: K-999}")
        assertEquals("K-1000", PackageState.nextId(dir))
    }

    @Test
    fun `collect führt alle Pakete zusammen, wiederholt rechnet es neu`() {
        package1()
        PackageLoop.close(root, "r1", 1)
        assertContains(failure { PackageLoop.collect(root, "r1") }, "Pakete offen: 2")
        package2()
        PackageLoop.close(root, "r1", 2)
        assertEquals(CollectResult(3, 2), PackageLoop.collect(root, "r1"))
        assertEquals(CollectResult(3, 2), PackageLoop.collect(root, "r1"))
        val candidates = RunFiles.yaml.readTree(dir.resolve("candidates.yaml").toFile())
        assertEquals(listOf("K-001", "K-002", "K-003"), candidates.map { it["id"].asText() })
        assertEquals(3, RunFiles.yaml.readTree(dir.resolve("verified.yaml").toFile()).size())
        assertEquals(3, RunFiles.yaml.readTree(dir.resolve("located.yaml").toFile())["results"].size())
        assertEquals(3, RunFiles.yaml.readTree(dir.resolve("coverage.yaml").toFile())["read"].size())
        assertTrue(dir.resolve("coverage-result.yaml").exists())
        assertTrue(PackageState.collected(dir))
        RunCheck.requireValid(root, "r1", CheckStep.EXTRACT)
    }

    @Test
    fun `collect mit einem Paket ohne Kandidaten`() {
        write("extract-input.yaml", "package: 1\npackages: 2\nsections: []")
        write("candidates.yaml", "[]")
        write("coverage.yaml", "read:\n  - {source: gemSpec_KT, section: \"2.2\"}\nrejected:\n  - {id: A_4, reason: \"Hinweis\"}")
        write("coverage-result.yaml", "sources: []\nviolations: []")
        PackageLoop.close(root, "r1", 1)
        package2()
        PackageLoop.close(root, "r1", 2)
        assertEquals(CollectResult(1, 2), PackageLoop.collect(root, "r1"))
        assertEquals(1, RunFiles.yaml.readTree(dir.resolve("located.yaml").toFile())["results"].size())
    }

    @Test
    fun `collect meldet doppelte IDs, fehlende Paketdateien und Abdeckungsfehler und setzt dann keine Marke`() {
        bothClosed()
        write(
            "pakete/2/candidates.yaml",
            "- {id: K-001, source: gemSpec_KT, section: \"3\", quote: \"MUSS C tun\", statement: z, note: null}",
        )
        assertContains(failure { PackageLoop.collect(root, "r1") }, "nicht eindeutig")
        write(
            "pakete/2/candidates.yaml",
            "- {id: K-003, source: gemSpec_KT, section: \"3\", quote: \"MUSS C tun\", statement: z, note: null}",
        )
        dir.resolve("pakete/2/coverage.yaml").deleteExisting()
        assertEquals("Paket 2: coverage.yaml fehlt", failure { PackageLoop.collect(root, "r1") })
        write("pakete/2/coverage.yaml", "read:\n  - {source: gemSpec_KT, section: \"3\"}\nrejected:\n  - {id: A_99, reason: x}")
        assertThrows<IllegalArgumentException> { PackageLoop.collect(root, "r1") }
        assertFalse(PackageState.collected(dir))
    }

    @Test
    fun `die Grenze von 15 Abschnitten gilt für ein offenes Paket, nicht für den zusammengeführten Stand`() {
        val reads = (1..16).joinToString("\n") { "  - {source: gemSpec_KT, section: \"$it\"}" }
        package1()
        write("coverage.yaml", "read:\n$reads\nrejected: []")
        assertContains(failure { RunCheck.requireValid(root, "r1", CheckStep.EXTRACT) }, "höchstens 15 je Paket")
        PackageLoop.close(root, "r1", 1)
        package2()
        PackageLoop.close(root, "r1", 2)
        write("candidates.yaml", "[]")
        write("coverage.yaml", "read:\n$reads\nrejected: []")
        RunCheck.requireValid(root, "r1", CheckStep.EXTRACT)
    }

    @Test
    fun `eine schon vergebene Kandidaten-ID im nächsten Paket meldet die extract-Prüfung`() {
        package1()
        PackageLoop.close(root, "r1", 1)
        write("extract-input.yaml", "package: 2\npackages: 2\nsections: []")
        write("candidates.yaml", "- {id: K-002, source: gemSpec_KT, section: \"3\", quote: \"MUSS C tun\", statement: z, note: null}")
        write("coverage.yaml", "read:\n  - {source: gemSpec_KT, section: \"3\"}\nrejected: []")
        assertContains(failure { RunCheck.requireValid(root, "r1", CheckStep.EXTRACT) }, "schon vergeben (erste freie ID K-003)")
    }

    @Test
    fun `ein Abschnitt eines anderen Pakets meldet die extract-Prüfung, solange Pakete offen sind`() {
        package1()
        write("coverage.yaml", "read:\n  - {source: gemSpec_KT, section: \"3\"}\nrejected: []")
        assertContains(failure { RunCheck.requireValid(root, "r1", CheckStep.EXTRACT) }, "gehört zu Paket 2, nicht zu Paket 1")
    }

    @Test
    fun `reset verwirft ein unfertiges Paket samt tmp-Rest, nach collect ist es verboten`() {
        package1()
        dir.resolve("pakete/.9.tmp").createDirectories()
        assertEquals(
            setOf("candidates.yaml", "coverage.yaml", "coverage-result.yaml", "located.yaml", "verified.yaml", ".9.tmp"),
            PackageLoop.reset(root, "r1").toSet(),
        )
        assertFalse(dir.resolve("candidates.yaml").exists() || dir.resolve("pakete/.9.tmp").exists())
        assertEquals(emptyList(), PackageLoop.reset(root, "r1"))
        bothClosed()
        PackageLoop.collect(root, "r1")
        assertContains(failure { PackageLoop.reset(root, "r1") }, "zusammengeführt")
        assertTrue(dir.resolve("candidates.yaml").exists(), "der zusammengeführte Stand bleibt")
    }

    @Test
    fun `assign-ids wartet auf alle Pakete und auf collect, frühere Läufe ohne pakete bleiben frei`() {
        assertFalse(runsAssign().contains("Pakete"), "ohne pakete/ kein Tor")
        package1()
        PackageLoop.close(root, "r1", 1)
        assertContains(runsAssign(), "Pakete offen: 2")
        package2()
        PackageLoop.close(root, "r1", 2)
        assertContains(runsAssign(), "nicht zusammengeführt")
        PackageLoop.collect(root, "r1")
        assertFalse(runsAssign().contains("Pakete"), "nach collect kein Tor mehr")
    }

    private fun runsAssign() = runCatching { AssignIds.run(root, "r1") }.exceptionOrNull()?.message.orEmpty()

    @Test
    fun `die Werkzeuge package-status, -close, -collect und -reset sind am Aufruf erreichbar`() {
        package1()
        val ok = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()

        fun call(vararg a: String) =
            de.tiregelwerk.sync.run(a.toList() + listOf("--root", root.toString()), PrintStream(ok), PrintStream(err))
        assertEquals(0, call("package-status", "--run", "r1"))
        assertEquals(0, call("package-close", "--run", "r1", "--paket", "1"))
        assertEquals(1, call("package-close", "--run", "r1", "--paket", "x"))
        assertContains(err.toString(), "--paket muss eine Zahl sein")
        assertEquals(1, call("package-collect", "--run", "r1"))
        assertContains(err.toString(), "Pakete offen: 2")
        package2()
        assertEquals(0, call("package-close", "--run", "r1", "--paket", "2"))
        assertEquals(0, call("package-collect", "--run", "r1"))
        assertEquals(1, call("package-reset", "--run", "r1"))
        assertContains(ok.toString(), "Paket 1 abgeschlossen: 2 Kandidaten")
        assertContains(ok.toString(), "2 Pakete zusammengeführt: 3 Kandidaten")
        dir.resolve("pakete/collected.yaml").deleteExisting()
        assertEquals(0, call("package-reset", "--run", "r1"))
        assertContains(ok.toString(), "verworfen: candidates.yaml")
    }
}
