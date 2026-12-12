package de.tiregelwerk.validate

import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.walk
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Datenlint: die Referenz-Einträge sind die gültige Basis, jeder Test bricht genau eine Regel. */
class DataLintTest {
    private val repo = Path.of("../..").toAbsolutePath().normalize()
    private val rules = repo.resolve("rules")
    private val referenz = rules.resolve("referenz")

    private val terminal = "data/model/components/beispielterminal.yaml"
    private val zugang = "data/model/components/beispielzugang.yaml"
    private val connection = "data/model/connections/beispielterminal-beispielzugang.yaml"
    private val flow = "data/model/flows/karte-lesen.yaml"
    private val rule = "data/model/rules/beispielterminal-ein-zugang.yaml"
    private val facts = "data/facts/gemSpec_Beispiel.yaml"
    private val source = "data/sources/gemSpec_Beispiel.yaml"

    private fun copy(): Path {
        val dir = Files.createTempDirectory("lint")
        referenz.walk().filter { Files.isRegularFile(it) && "/data/" in it.toString() }.forEach {
            val target = dir.resolve(it.relativeTo(referenz).toString())
            Files.createDirectories(target.parent)
            it.copyTo(target)
        }
        return dir
    }

    /** Ersetzt [old] durch [new] in [file] einer Kopie der Referenz und erwartet eine Meldung mit [text] zu [field]. */
    private fun broken(
        file: String,
        old: String,
        new: String,
        field: String,
        text: String,
    ): List<Finding> {
        val root = copy()
        val path = root.resolve(file)
        assertTrue(old in path.readText(), "Referenz enthält '$old' nicht")
        path.writeText(path.readText().replace(old, new))
        val findings = DataLint.check(root, rules)
        assertTrue(
            findings.any { it.file == file && it.field == field && text in it.message },
            "keine Meldung '$field: $text' in $findings",
        )
        return findings
    }

    @Test
    fun `reference entries pass the lint`() = assertEquals(emptyList(), DataLint.check(referenz, rules))

    @Test
    fun `field order per kind`() {
        broken(
            zugang,
            "kind: service\nsummary: Spricht über SICCT mit dem Beispielterminal.\n",
            "summary: Spricht über SICCT mit dem Beispielterminal.\nkind: service\n",
            "$",
            "Reihenfolge",
        )
        broken(
            facts,
            "  section: \"5.1\"\n  statement: Der Beispielzugang liest Karten, indem er einen Leseauftrag an das Beispielterminal sendet.\n",
            "  statement: Der Beispielzugang liest Karten, indem er einen Leseauftrag an das Beispielterminal sendet.\n  section: \"5.1\"\n",
            "$",
            "Reihenfolge",
        )
        broken(source, "version: \"1.0.0\"\nretrieved: 2026-11-28\n", "retrieved: 2026-11-28\nversion: \"1.0.0\"\n", "$", "Reihenfolge")
    }

    @Test
    fun `field order in steps and previous`() {
        broken(
            flow,
            "    from: beispielzugang\n    to: beispielterminal\n",
            "    to: beispielterminal\n    from: beispielzugang\n",
            "steps[0].",
            "Reihenfolge",
        )
        broken(
            terminal,
            "  - validFrom: 2017-01-01\n    validUntil: 2026-12-31\n",
            "  - validUntil: 2026-12-31\n    validFrom: 2017-01-01\n",
            "previous[0].",
            "Reihenfolge",
        )
        broken(
            terminal,
            "    basedOn: [F-BSP-001]\n    status: bestätigt\n",
            "    status: bestätigt\n    basedOn: [F-BSP-001]\n",
            "previous[0].",
            "Reihenfolge",
        )
    }

    @Test
    fun `empty optional fields are omitted`() {
        broken(zugang, "validFrom: 2020-01-01\n", "validFrom: 2020-01-01\nvalidUntil: null\n", "validUntil", "weglassen")
        broken(zugang, "aliases: [BZ]", "aliases: []", "aliases", "weglassen")
    }

    @Test
    fun `flow and block style`() {
        broken(
            zugang,
            "lastChange: {type: neu, date: 2026-11-28}",
            "lastChange:\n  type: neu\n  date: 2026-11-28",
            "lastChange",
            "Flow-Map",
        )
        broken(connection, "a: {component: beispielterminal}", "a:\n  component: beispielterminal", "a", "Flow-Map")
        broken(zugang, "basedOn: [F-BSP-002]", "basedOn:\n  - F-BSP-002", "basedOn", "Flow-Liste")
        broken(flow, "    basedOn: [F-BSP-003]\n  - n: 2", "    basedOn:\n      - F-BSP-003\n  - n: 2", "basedOn", "Flow-Liste")
        broken(
            source,
            "deadlines:\n  - what: Pflicht für Neuzulassung\n    date: 2027-01-01",
            "deadlines: [{what: Pflicht für Neuzulassung, date: 2027-01-01}]",
            "deadlines",
            "Block-Liste",
        )
    }

    @Test
    fun `summary and statement end with a period`() {
        broken(zugang, "mit dem Beispielterminal.", "mit dem Beispielterminal", "summary", "Punkt")
        broken(terminal, "mit mehreren Beispielzugängen gepairt.", "mit mehreren Beispielzugängen gepairt", "previous[0].summary", "Punkt")
        broken(facts, "über das LAN.", "über das LAN", "statement", "Punkt")
    }

    @Test
    fun `forbidden starts`() {
        broken(rule, "summary: Ein Beispielterminal", "summary: Dieses Beispielterminal", "summary", "verbotener Anfang 'Dieses'")
        broken(facts, "statement: Der Beispielzugang", "statement: Dort liest der Beispielzugang", "statement", "verbotener Anfang 'Dort'")
        // Kein Treffer, wenn das Wort nur so beginnt
        val ok = copy()
        ok.resolve(facts).let {
            it.writeText(it.readText().replace("statement: Der Beispielzugang", "statement: Hierarchisch liest der Beispielzugang"))
        }
        assertTrue(DataLint.check(ok, rules).none { "Anfang" in it.message })
    }

    @Test
    fun `spec keywords in capitals`() {
        broken(facts, "ist gleichzeitig nur", "DARF gleichzeitig nur", "statement", "'DARF'")
    }

    @Test
    fun `component summary starts with a verb`() {
        broken(zugang, "summary: Spricht", "summary: Der Beispielzugang spricht", "summary", "Artikel 'Der'")
        broken(zugang, "summary: Spricht", "summary: spricht", "summary", "großgeschriebenem Verb")
        broken(zugang, "summary: Spricht über SICCT", "summary: Beispielzugang über SICCT", "summary", "Namen der Komponente")
    }

    @Test
    fun `connection summary names the protocol`() {
        broken(connection, "sprechen SICCT über", "sprechen über", "summary", "'SICCT'")
    }

    @Test
    fun `vocabulary forbidden synonyms`() {
        broken(zugang, "mit dem Beispielterminal.", "mit dem Kartenleser.", "summary", "Synonym 'Kartenleser'")
        broken(zugang, "mit dem Beispielterminal.", "mit dem Gehäuse des Kartenlesers.", "summary", "Synonym 'Kartenleser'")
        broken(facts, "Der Beispielzugang liest", "Der Connector liest", "statement", "Synonym 'Connector'")
        // Ausnahme: Eigenname
        val ok = copy()
        ok.resolve(facts).let { it.writeText(it.readText().replace("per SICCT", "per Connector Event Transport Protocol")) }
        assertTrue(DataLint.check(ok, rules).none { "Connector" in it.message })
    }

    @Test
    fun `vocabulary alias only`() {
        broken(facts, "Ein Beispielterminal ist", "Ein eHealth-KT ist", "statement", "'eHealth-KT'")
        broken(facts, "Ein Beispielterminal ist", "Ein KT ist", "statement", "'KT'")
        broken(facts, "über das LAN.", "über das KT.", "statement", "'KT'")
        // Teil eines Bezeichners zählt nicht
        val ok = copy()
        ok
            .resolve(
                facts,
            ).let { it.writeText(it.readText().replace("per SICCT", "per SICCT mit ShS.KT.AUT und Remote-PIN-KT laut gemSpec_KT")) }
        assertTrue(DataLint.check(ok, rules).none { "'KT'" in it.message })
    }

    @Test
    fun `vocabulary forbidden words in all texts`() {
        broken(terminal, "Ausführliche Beschreibung", "Wichtig: Beschreibung", "description", "'wichtig'")
        broken(terminal, "note: Ab 2027 ist", "note: Künftig ist", "lastChange.note", "'künftig'")
        broken(rule, "ist gleichzeitig nur", "ist, siehe oben, gleichzeitig nur", "summary", "'siehe'")
    }

    @Test
    fun `Abschnittsverweis im Text wird gemeldet, die Referenz ohne Verweis bleibt ohne Meldung`() {
        assertTrue(DataLint.check(copy(), rules).none { "Abschnittsverweis" in it.message })
        broken(
            facts,
            "gleichzeitig nur mit einem Beispielzugang gepairt.",
            "laut Kapitel 6.1 nur mit einem Beispielzugang gepairt.",
            "statement",
            "Abschnittsverweis 'Kapitel 6.1'",
        )
        broken(
            facts,
            "gleichzeitig nur mit einem Beispielzugang gepairt.",
            "nach Abschnitt 3 nur mit einem Beispielzugang gepairt.",
            "statement",
            "Abschnittsverweis 'Abschnitt 3'",
        )
    }

    @Test
    fun `ids of components and flows`() {
        broken(zugang, "id: beispielzugang", "id: bsp-zugang", "id", "'beispielzugang'")
        broken(flow, "id: karte-lesen", "id: karte-auslesen", "id", "'karte-lesen'")
        assertEquals("elektronisches-gesundheitskarten-terminal", DataLint.kebab("Elektronisches Gesundheitskarten-Terminal"))
        assertEquals("schluessel-fuer-aerzte-strasse", DataLint.kebab("Schlüssel für Ärzte (Straße)"))
    }

    @Test
    fun `legacy ids are exempt`() {
        val root = copy()
        root.resolve(zugang).let { it.writeText(it.readText().replace("id: beispielzugang", "id: bsp-zugang")) }
        val vocab = Files.createTempDirectory("rules")
        vocab
            .resolve(
                "vocabulary.yaml",
            ).writeText(rules.resolve("vocabulary.yaml").readText().replace("legacyIds: []", "legacyIds: [bsp-zugang]"))
        assertTrue(DataLint.check(root, vocab).none { it.field == "id" })
    }

    @Test
    fun `ids of connections and rules`() {
        broken(connection, "id: beispielterminal-beispielzugang", "id: beispielzugang-beispielterminal", "id", "<id von a>-<id von b>")
        broken(rule, "id: beispielterminal-ein-zugang", "id: beispielzugang-ein-zugang", "id", "'beispielterminal-'")
        broken(rule, "id: beispielterminal-ein-zugang", "id: beispielterminal-zugang", "id", "2 bis 4")
        broken(rule, "id: beispielterminal-ein-zugang", "id: beispielterminal-nur-ein-zugang-je-terminal", "id", "2 bis 4")
    }

    @Test
    fun `missing vocabulary is an error`() {
        val findings = DataLint.check(copy(), Files.createTempDirectory("leer"))
        assertEquals(1, findings.size)
        assertTrue("Wortschatz nicht lesbar" in findings.single().message)
    }

    @Test
    fun `main runs the lint when rules exist`() {
        val root = copy()
        Files.createDirectories(root.resolve("schema"))
        repo
            .resolve("schema")
            .toFile()
            .listFiles()!!
            .forEach { it.copyTo(root.resolve("schema/${it.name}").toFile()) }
        Files.createDirectories(root.resolve("rules"))
        rules.resolve("vocabulary.yaml").copyTo(root.resolve("rules/vocabulary.yaml"))
        assertEquals(0, run(arrayOf(root.toString()), PrintStream(ByteArrayOutputStream())))
        root.resolve(zugang).let { it.writeText(it.readText().replace("mit dem Beispielterminal.", "mit dem Kartenleser.")) }
        val out = ByteArrayOutputStream()
        assertEquals(1, run(arrayOf(root.toString()), PrintStream(out)))
        assertTrue("Kartenleser" in out.toString())
    }

    @Test
    fun `statement allows 300 characters and rejects 301`() {
        val vocab = Vocabulary.read(rules.resolve("vocabulary.yaml"))
        assertEquals(emptyList(), DataLint.statement(vocab, "x".repeat(299) + "."))
        assertEquals(listOf("länger als 300 Zeichen"), DataLint.statement(vocab, "x".repeat(300) + "."))
    }
}
