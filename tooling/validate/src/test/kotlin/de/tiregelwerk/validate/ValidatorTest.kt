package de.tiregelwerk.validate

import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.io.path.copyTo
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.walk
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ValidatorTest {
    private val fixtures = Path.of("../model/src/test/resources/fixtures").toAbsolutePath().normalize()
    private val schemaDir = Path.of("../../schema").toAbsolutePath().normalize()
    private val today = LocalDate.parse("2026-12-01")

    private fun copy(): Path {
        val dir = Files.createTempDirectory("repo")
        fixtures.walk().filter { Files.isRegularFile(it) }.forEach {
            val target = dir.resolve(it.relativeTo(fixtures).toString())
            Files.createDirectories(target.parent)
            it.copyTo(target)
        }
        return dir
    }

    private fun validate(root: Path) = Validator.validate(root, schemaDir, today)

    /** Ändert eine Fixture-Datei gezielt und erwartet eine Meldung mit [text] zur Datei [file]. */
    private fun broken(
        file: String,
        old: String,
        new: String,
        text: String,
    ): List<Finding> {
        val root = copy()
        val path = root.resolve(file)
        assertTrue(old in path.readText(), "Fixture enthält '$old' nicht")
        path.writeText(path.readText().replace(old, new))
        val findings = validate(root)
        assertTrue(findings.any { it.file == file && text in it.toString() }, "keine Meldung '$text' in $findings")
        return findings
    }

    private val terminal = "data/model/components/bsp-terminal.yaml"
    private val zugang = "data/model/components/bsp-zugang.yaml"
    private val flow = "data/model/flows/bsp-karte-lesen.yaml"

    @Test
    fun `valid fixtures give no finding`() = assertEquals(emptyList(), validate(fixtures))

    @Test
    fun `check 1 schema`() {
        broken(zugang, "summary: Spricht über SICCT mit dem Terminal.\n", "", "summary")
        broken(zugang, "revision: 1", "revision: 0", "revision")
        broken(terminal, "  note: Ab 2027 ist das Terminal nur noch mit einem Zugang gepairt.\n", "", "note")
        broken("data/model/rules/bsp-ein-zugang-je-terminal.yaml", "basedOn: [F-BSP-001]", "basedOn: []", "basedOn")
        broken(
            "data/model/flows/bsp-karte-lesen.yaml",
            "    message: Leseauftrag\n    basedOn: [F-BSP-003]",
            "    message: Leseauftrag\n    basedOn: []",
            "basedOn",
        )
    }

    @Test
    fun `check 2 ids`() {
        broken("data/facts/gemSpec_Beispiel.yaml", "id: F-BSP-002", "id: F-BSP-001", "doppelt")
        broken(zugang, "id: bsp-zugang", "id: bsp-andere", "Dateiname")
        broken("data/facts/gemSpec_Beispiel.yaml", "id: F-BSP-003", "id: F-XYZ-003", "F-BSP-")
        val renamed = copy()
        renamed
            .resolve(
                "data/sources/gemSpec_Beispiel.yaml",
            ).let { it.writeText(it.readText().replace("factPrefix: BSP", "factPrefix: KT")) }
        assertTrue(validate(renamed).any { "F-KT-" in it.message })
        val root = copy()
        root.resolve("data/facts/gemSpec_Beispiel.yaml").copyTo(root.resolve("data/facts/gemSpec_Anders.yaml"))
        assertTrue(validate(root).any { it.file == "data/facts/gemSpec_Anders.yaml" && "Fakten-Datei" in it.message })
        val twoPrefixes = copy()
        val src = twoPrefixes.resolve("data/sources/gemSpec_Zwei.yaml")
        src.writeText(twoPrefixes.resolve("data/sources/gemSpec_Beispiel.yaml").readText().replace("gemSpec_Beispiel", "gemSpec_Zwei"))
        assertTrue(validate(twoPrefixes).any { "factPrefix 'BSP' doppelt" in it.message })
    }

    @Test
    fun `check 3 references`() {
        broken(zugang, "basedOn: [F-BSP-002]", "basedOn: [F-BSP-099]", "unbekannte fact")
        broken(
            "data/facts/gemSpec_Beispiel.yaml",
            "source: gemSpec_Beispiel\n  section: \"4.3\"",
            "source: gemSpec_Nix\n  section: \"4.3\"",
            "unbekannte source",
        )
        broken(
            "data/model/connections/bsp-terminal-zugang.yaml",
            "b: { component: bsp-zugang }",
            "b: { component: bsp-nix }",
            "unbekannte component",
        )
        broken(flow, "via: bsp-terminal-zugang", "via: bsp-nix", "unbekannte connection")
        broken("data/model/rules/bsp-ein-zugang-je-terminal.yaml", "bsp-zugang]", "bsp-nix]", "unbekannte model")
    }

    @Test
    fun `check 5 flow`() {
        broken(flow, "n: 2", "n: 3", "lückenlos")
        val root = copy()
        root.resolve("data/model/components/bsp-dritter.yaml").writeText(
            root
                .resolve(zugang)
                .readText()
                .replace("id: bsp-zugang", "id: bsp-dritter"),
        )
        val path = root.resolve(flow)
        path.writeText(path.readText().replaceFirst("to: bsp-terminal", "to: bsp-dritter"))
        assertTrue(validate(root).any { "verbindet nicht genau" in it.message })
    }

    @Test
    fun `check 6 validity`() {
        broken(terminal, "validUntil: null", "validUntil: 2026-01-01", "vor validFrom")
        broken(zugang, "status: bestätigt", "status: entfallen", "entfallen")
        broken(zugang, "validFrom: 2020-01-01", "validFrom: 2020-01-01\nvalidUntil: 2021-01-01", "entfallen")
        // Verweis auf Eintrag, der beim validFrom des Verweisenden schon entfallen war.
        val root = copy()
        root.resolve(zugang).let {
            it.writeText(
                it.readText().replace(
                    "status: bestätigt\nvalidFrom: 2020-01-01",
                    "status: entfallen\nvalidFrom: 2010-01-01\nvalidUntil: 2015-01-01",
                ),
            )
        }
        assertTrue(validate(root).any { "schon entfallen" in it.message })
    }

    @Test
    fun `check 7 sources`() {
        val file = "data/sources/gemSpec_Beispiel.yaml"
        broken(file, "gemSpec_Beispiel_V1.0.0/", "latest/x/", "latest")
        broken(file, "gemspec.gematik.de", "example.com", "Domain")
        broken(file, "gemspec.gematik.de", "evilgematik.de", "Domain")
    }

    @Test
    fun `check 8 llm rules`() {
        broken(zugang, "summary: Spricht über SICCT mit dem Terminal.", "summary: ${"x".repeat(121)}", "120")
        broken(zugang, "summary: Spricht über SICCT mit dem Terminal.", "summary: |\n  a\n  b", "einzeilig")
        broken(zugang, "aliases: [BZ]", "aliases: []", "Alias")
        broken(terminal, "description: >\n  Ausführliche Beschreibung des Beispielterminals.", "description: ${"x".repeat(1501)}", "1500")
        val facts = "data/facts/gemSpec_Beispiel.yaml"
        broken(facts, "statement: Terminal und Zugang", "statement: Dieses Terminal und Zugang", "Kontext")
        broken(facts, "statement: Der Zugang liest", "statement: ${"x".repeat(301)} Der Zugang liest", "300")
        broken(zugang, "kind: service", "kind: gadget", "kind")
    }

    @Test
    fun `check 9 changes without git`() {
        broken(terminal, "validUntil: 2026-12-31", "validUntil: 2026-12-30", "lückenlos")
        broken(terminal, "validUntil: 2026-12-31", "validUntil: 2027-02-01", "lückenlos")
        broken(zugang, "lastChange: { type: neu, date: 2026-11-28 }", "lastChange: { type: korrektur, date: 2026-11-28 }", "note")
        broken(zugang, "lastChange: { type: neu, date: 2026-11-28 }", "lastChange: { type: neu }", "date")
    }

    @Test
    fun `check 10 archive`() {
        // data verweist nach archive: die Quelle wandert ins Archiv.
        val root = copy()
        val dest = Files.createDirectories(root.resolve("archive/2026/sources"))
        Files.move(root.resolve("data/sources/gemSpec_Beispiel.yaml"), dest.resolve("gemSpec_Beispiel.yaml"))
        assertTrue(validate(root).any { it.file.startsWith("data/") && "archive/" in it.message })

        // Hinweis, dass etwas archiviert werden könnte; kein Fehler.
        val late = Validator.validate(fixtures, schemaDir, LocalDate.parse("2029-02-01"))
        assertTrue(late.single().let { it.severity == Severity.HINT && "archiviert" in it.message && it.file == terminal })
    }

    @Test
    fun `unparsable yaml is reported`() {
        broken(zugang, "id: bsp-zugang", "id: [", "nicht lesbar")
    }

    @Test
    fun `exit codes`() {
        val root = copy()
        root.resolve("schema").let { Files.createDirectories(it) }
        schemaDir.toFile().listFiles()!!.forEach { it.copyTo(root.resolve("schema/${it.name}").toFile()) }
        val buffer = ByteArrayOutputStream()
        assertEquals(0, run(arrayOf(root.toString()), PrintStream(buffer)))
        assertEquals(0, buffer.size())

        root.resolve(zugang).let { it.writeText(it.readText().replace("aliases: [BZ]", "aliases: []")) }
        val out = ByteArrayOutputStream()
        assertEquals(1, run(arrayOf(root.toString()), PrintStream(out)))
        assertEquals(
            1,
            out
                .toString()
                .trim()
                .lines()
                .size,
        )
    }
}
