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
    fun `validFrom darf nicht vor dem Beginn der referenzierten Einträge liegen`() {
        val conn = "data/model/connections/bsp-terminal-zugang.yaml"
        // Zugang beginnt 2020-01-01: Verbindung ab 2019 ist zu früh, Meldung nennt Feld und beide Daten.
        val f =
            broken(
                conn,
                "validFrom: 2020-01-01",
                "validFrom: 2019-01-01",
                "b.component: validFrom (2019-01-01) liegt vor dem Beginn von 'bsp-zugang' (2020-01-01)",
            )
        assertEquals(1, f.size, "$f")
        // Das Terminal gilt im aktuellen Stand erst ab 2027, begann aber 2017: maßgeblich ist der erste Beginn.
        broken(
            conn,
            "validFrom: 2020-01-01",
            "validFrom: 2016-12-31",
            "a.component: validFrom (2016-12-31) liegt vor dem Beginn von 'bsp-terminal' (2017-01-01)",
        )
        broken(
            "data/model/rules/bsp-ein-zugang-je-terminal.yaml",
            "validFrom: 2020-01-01",
            "validFrom: 2019-06-01",
            "subjects[1]: validFrom (2019-06-01) liegt vor dem Beginn von 'bsp-zugang' (2020-01-01)",
        )
        broken(
            flow,
            "validFrom: 2020-01-01",
            "validFrom: 2019-06-01",
            "steps[0].from: validFrom (2019-06-01) liegt vor dem Beginn von 'bsp-zugang'",
        )
        broken(
            flow,
            "validFrom: 2020-01-01",
            "validFrom: 2019-06-01",
            "steps[0].via: validFrom (2019-06-01) liegt vor dem Beginn von 'bsp-terminal-zugang'",
        )
    }

    @Test
    fun `validFrom gleich dem Beginn des Ziels und frühere Stände des Eintrags bleiben ohne Meldung`() {
        // Gleiches Datum ist erlaubt (Fixtures: Verbindung, Regel und Ablauf beginnen am Tag der Komponente).
        assertEquals(emptyList(), validate(fixtures))
        // Ein früherer Stand (previous) des verweisenden Eintrags darf vor dem Ziel liegen.
        val root = copy()
        root.resolve("data/model/connections/bsp-terminal-zugang.yaml").let {
            it.writeText(
                it.readText().replace("validFrom: 2020-01-01", "validFrom: 2026-07-01") +
                    "previous:\n  - {validFrom: 2010-01-01, validUntil: 2026-06-30, basedOn: [F-BSP-002], status: bestätigt}\n",
            )
        }
        assertEquals(emptyList(), validate(root))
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

    private val facts = "data/facts/gemSpec_Beispiel.yaml"
    private val base = "https://gemspec.gematik.de/docs/gemSpec/gemSpec_Beispiel/gemSpec_Beispiel_V1.0.0/"

    /** Hängt `locator` an Fakt F-BSP-001 und liefert alle Meldungen. */
    private fun withLocator(locator: String): List<Finding> {
        val root = copy()
        val path = root.resolve(facts)
        val old = "  statement: Ein Beispielterminal ist gleichzeitig nur mit einem Zugang gepairt.\n"
        assertTrue(old in path.readText())
        path.writeText(path.readText().replace(old, old + "  locator: $locator\n"))
        return validate(root)
    }

    @Test
    fun `locator am Fakt ist optional und gueltig`() {
        assertEquals(
            emptyList(),
            withLocator("{ section: \"4.2.1\", page: 42, anchor: A_90001, requirement: A_90001, keyword: MUSS, link: \"$base#A_90001\" }"),
        )
        assertEquals(emptyList(), withLocator("{ link: \"$base\" }"))
        assertEquals(emptyList(), withLocator("{ requirement: TIP1-A_2971, keyword: DARF NICHT, page: 1 }"))
        assertEquals(emptyList(), withLocator("{ link: \"$base#page=7\" }"))
    }

    @Test
    fun `locator Schema lehnt Unbekanntes, leeres und falsche Werte ab`() {
        listOf(
            "{ keyword: KÖNNTE }" to "keyword",
            "{ page: 0 }" to "page",
            "{ requirement: X_1 }" to "requirement",
            "{ foo: bar }" to "foo",
            "{}" to "locator",
            "{ link: \"http://gemspec.gematik.de/x\" }" to "link",
        ).forEach { (locator, field) ->
            val findings = withLocator(locator)
            assertTrue(findings.any { it.file == facts && field in it.toString() }, "$locator: keine Meldung zu '$field' in $findings")
        }
    }

    @Test
    fun `Schema-Meldung aus data nennt das Feld als JSONPath`() {
        val f = withLocator("{ page: 0 }").filter { it.file == facts && "page" in it.field }
        assertEquals(listOf("$.locator.page"), f.map { it.field }, "$f")
    }

    @Test
    fun `locator link nur auf erlaubten Domains und zur Quelle passend`() {
        fun has(
            locator: String,
            text: String,
        ) = assertTrue(withLocator(locator).any { it.file == facts && text in it.toString() }, "$locator: keine Meldung '$text'")
        has("{ link: \"https://example.org/x\" }", "gematik.de")
        has("{ link: \"https://gemspec.gematik.de.evil.example/x\" }", "gematik.de")
        has("{ link: \"https://gemspec.gematik.de/docs/gemSpec/gemSpec_Beispiel/latest/#A_1\" }", "latest")
        has("{ link: \"https://gemspec.gematik.de/docs/gemSpec/gemSpec_Beispiel/gemSpec_Beispiel_V2.0.0/#A_1\" }", "Version 1.0.0")
        has("{ link: \"https://gemspec.gematik.de/docs/gemSpec/gemSpec_Anderes/gemSpec_Anderes_V1.0.0/\" }", "gehört nicht zur Quelle")
        has("{ section: \"9.9\" }", "weicht von section")
    }
}
