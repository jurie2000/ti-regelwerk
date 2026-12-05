package de.tiregelwerk.validate

import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** R-005: Befundlisten `review/<pr>.yaml` (Schema `review.json` und Bezüge). */
class ReviewTest {
    private val fixtures = Path.of("src/test/resources/review").toAbsolutePath()
    private val schemaDir = Path.of("../../schema").toAbsolutePath().normalize()

    /** Repo mit den beiden Fixture-Befundlisten (Code-PR 12, Daten-PR 13). */
    private fun repo(): Path {
        val root = Files.createTempDirectory("review")
        val dir = root.resolve("review").createDirectories()
        listOf("12.yaml", "13.yaml").forEach { fixtures.resolve(it).copyTo(dir.resolve(it)) }
        return root
    }

    private fun check(root: Path) = Review.check(root, schemaDir)

    /** Ändert [file] in review/ und gibt die einzige Meldung zurück; mehr oder weniger als eine Meldung ist ein Fehler. */
    private fun single(
        file: String,
        old: String,
        new: String,
    ): Finding {
        val root = repo()
        val path = root.resolve("review/$file")
        assertTrue(old in path.readText(), "Fixture enthält '$old' nicht")
        path.writeText(path.readText().replace(old, new))
        val findings = check(root)
        assertEquals(1, findings.size, "$findings")
        assertEquals("review/$file", findings.single().file)
        return findings.single()
    }

    /** Erwartet genau eine Meldung aus der Bezugsprüfung, die [text] enthält. */
    private fun broken(
        file: String,
        old: String,
        new: String,
        text: String,
    ) {
        val f = single(file, old, new)
        assertTrue(text in f.toString(), "keine Meldung '$text' in $f")
    }

    /** Erwartet genau eine Meldung aus dem Schema (Feld = instanceLocation, beginnt mit `$`) zum Feld [field]. */
    private fun schemaBroken(
        file: String,
        old: String,
        new: String,
        field: String,
    ) {
        val f = single(file, old, new)
        assertTrue(f.field.startsWith("$") && field in f.field, "keine Schema-Meldung zu '$field': $f")
    }

    private fun extra(
        file: String,
        text: String,
    ): List<Finding> {
        val root = repo()
        root.resolve("review/$file").writeText(text)
        return check(root)
    }

    @Test
    fun `valid code and data review lists give no finding`() = assertEquals(emptyList(), check(repo()))

    @Test
    fun `repo without review directory gives no finding`() = assertEquals(emptyList(), check(Files.createTempDirectory("leer")))

    @Test
    fun `schema rejects unknown severity`() = schemaBroken("13.yaml", "schwere: niedrig", "schwere: info", "schwere")

    @Test
    fun `schema rejects unknown view in finding`() =
        schemaBroken("13.yaml", "sicht: einheitlichkeit\n    schwere", "sicht: stil\n    schwere", "sicht")

    @Test
    fun `schema rejects unknown status`() = schemaBroken("13.yaml", "status: offen", "status: vertagt", "status")

    @Test
    fun `schema finding names the field as JSONPath with index`() =
        assertEquals("$.befunde[0].status", single("13.yaml", "status: offen", "status: vertagt").field)

    @Test
    fun `schema rejects finding without fix`() =
        schemaBroken("12.yaml", "    fix: \"Redirects abschalten und jedes Ziel gegen die Host-Allowlist prüfen\"\n", "", "befunde")

    @Test
    fun `schema rejects malformed id`() = schemaBroken("13.yaml", "id: B-01", "id: X-1", "id")

    @Test
    fun `schema rejects non-numeric pr`() = schemaBroken("12.yaml", "pr: 12", "pr: zwölf", "pr")

    @Test
    fun `missing view is reported`() = broken("12.yaml", "  - sicht: clean-code\n    ergebnis: geprueft\n", "", "Sicht clean-code fehlt")

    @Test
    fun `duplicate view is reported`() =
        broken(
            "13.yaml",
            "  - sicht: llm\n    ergebnis: geprueft\n",
            "  - sicht: llm\n    ergebnis: geprueft\n  - sicht: belege\n    ergebnis: geprueft\n",
            "Sicht belege doppelt",
        )

    @Test
    fun `view of the other type is reported`() =
        broken(
            "13.yaml",
            "  - sicht: llm\n    ergebnis: geprueft\n",
            "  - sicht: llm\n    ergebnis: geprueft\n  - sicht: tests\n    ergebnis: geprueft\n",
            "Sicht tests gehört nicht zu typ daten",
        )

    @Test
    fun `not affected needs a reason`() =
        broken("12.yaml", "    grund: Auslöser A fehlt, kein neues Modul\n", "", "Sicht architektur ist nicht-betroffen ohne grund")

    @Test
    fun `finding needs a checked view`() =
        broken(
            "12.yaml",
            "  - id: B-02\n    sicht: tests",
            "  - id: B-02\n    sicht: performance",
            "Sicht performance ist nicht als geprueft beantwortet",
        )

    @Test
    fun `fixed finding needs a proof`() = broken("12.yaml", "nachweis: abc1234", "nachweis: null", "Status behoben braucht einen Nachweis")

    @Test
    fun `blank proof is no proof`() = broken("12.yaml", "nachweis: abc1234", "nachweis: \" \"", "Status behoben braucht einen Nachweis")

    @Test
    fun `refuted finding needs a proof`() =
        broken(
            "12.yaml",
            "    nachweis: \"Test FetchTest.`redirect auf fremden Host bricht ab` besteht seit abc1234\"\n",
            "    nachweis: null\n",
            "Status widerlegt braucht einen Nachweis",
        )

    @Test
    fun `open finding must not have a proof`() =
        broken("13.yaml", "nachweis: null", "nachweis: abc1234", "Status offen, aber Nachweis gesetzt")

    @Test
    fun `open finding with blank proof is accepted`() {
        val root = repo()
        root.resolve("review/13.yaml").let { it.writeText(it.readText().replace("nachweis: null", "nachweis: \" \"")) }
        assertEquals(emptyList(), check(root))
    }

    @Test
    fun `pr must match the file name`() = broken("12.yaml", "pr: 12", "pr: 14", "passt nicht zum Dateinamen 12.yaml")

    @Test
    fun `kind of code PR must be a code kind`() = broken("12.yaml", "art: tooling", "art: spec", "'spec' passt nicht zu typ code")

    @Test
    fun `kind of data PR must be a data kind`() = broken("13.yaml", "art: neu", "art: tooling", "'tooling' passt nicht zu typ daten")

    @Test
    fun `finding ids are unique per list`() =
        broken(
            "13.yaml",
            "    nachweis: null\n",
            "    nachweis: null\n  - id: B-01\n    sicht: llm\n    schwere: niedrig\n    ort: x\n    regel: x\n    befund: x\n" +
                "    fix: x\n    status: offen\n    nachweis: null\n",
            "ID B-01 doppelt",
        )

    @Test
    fun `unreadable file is reported with line and column`() {
        val f = single("13.yaml", "pr: 13", "pr: [13")
        // `pr: [13` steht in Zeile 2; der Parser bemerkt die offene Klammer am Anfang von Zeile 3.
        assertEquals("Zeile 3, Spalte 4", f.field, "$f")
        assertTrue(f.message.startsWith("nicht lesbar: "), "$f")
    }

    @Test
    fun `empty review list gives one finding instead of a crash`() {
        val findings = extra("14.yaml", "# nur Kommentar\n")
        assertEquals(listOf(Finding("review/14.yaml", "$", "leer")), findings)
    }

    @Test
    fun `other extension in review is reported, not skipped`() {
        val findings = extra("14.yml", "pr: 14\n")
        assertEquals(listOf("review/14.yml"), findings.map { it.file }, "$findings")
        assertTrue("nur Dateien <pr>.yaml" in findings.single().message)
    }

    @Test
    fun `symlink in review is reported, not followed`() {
        val root = repo()
        Files.createSymbolicLink(root.resolve("review/14.yaml"), fixtures.resolve("13.yaml"))
        val findings = check(root)
        assertEquals(listOf("review/14.yaml"), findings.map { it.file }, "$findings")
        assertTrue("kein Symlink" in findings.single().message)
    }

    private fun tree(text: String) =
        de.tiregelwerk.model.CatalogLoader.yaml
            .readTree(text)

    private val before = fixtures.resolve("13.yaml").readText()

    @Test
    fun `changes ignores status and proof`() =
        assertEquals(
            emptyList(),
            Review.changes(
                tree(before),
                tree(before.replace("status: offen", "status: behoben").replace("nachweis: null", "nachweis: abc")),
            ),
        )

    private val b2 = "  - {id: B-02, sicht: llm, schwere: niedrig, ort: x, regel: x, befund: x, fix: x, status: offen, nachweis: null}\n"

    @Test
    fun `changes reports changed field`() =
        assertEquals(listOf("B-01"), Review.changes(tree(before), tree(before.replace("schwere: niedrig", "schwere: mittel"))))

    @Test
    fun `changes reports added finding`() = assertEquals(listOf("B-02"), Review.changes(tree(before), tree(before + b2)))

    @Test
    fun `changes reports removed finding`() = assertEquals(listOf("B-02"), Review.changes(tree(before + b2), tree(before)))

    @Test
    fun `changes lists several changed findings sorted by id`() {
        val after = before.replace("schwere: niedrig", "schwere: mittel") + b2.replace("fix: x", "fix: y")
        assertEquals(listOf("B-01", "B-02"), Review.changes(tree(before + b2), tree(after)))
    }

    @Test
    fun `changes reports changed header and views before findings`() {
        val after = before.replace("art: neu", "art: korrektur").replace("schwere: niedrig", "schwere: mittel")
        assertEquals(listOf("art", "B-01"), Review.changes(tree(before), tree(after)))
        val views =
            before.replace(
                "  - sicht: llm\n    ergebnis: geprueft\n",
                "  - sicht: llm\n    ergebnis: nicht-betroffen\n    grund: x\n",
            )
        assertEquals(listOf("sichten"), Review.changes(tree(before), tree(views)))
    }

    @Test
    fun `open count counts only open findings`() {
        assertEquals(1, Review.openCount(tree(before)))
        assertEquals(0, Review.openCount(tree(before.replace("status: offen", "status: behoben"))))
    }

    @Test
    fun `main reports review findings and fails`() {
        val root = repo()
        val schema = root.resolve("schema").createDirectories()
        Files.copy(schemaDir.resolve("review.json"), schema.resolve("review.json"))
        root.resolve("review/12.yaml").let { it.writeText(it.readText().replace("nachweis: abc1234", "nachweis: null")) }
        val out = ByteArrayOutputStream()
        assertEquals(1, run(arrayOf(root.toString()), PrintStream(out)))
        assertTrue("review/12.yaml:befunde[B-01].nachweis: Status behoben braucht einen Nachweis" in out.toString(), out.toString())
    }

    @Test
    fun `open data finding must name existing fact IDs in ort`() {
        val root = repo()
        root
            .resolve("data/facts")
            .createDirectories()
            .resolve("q.yaml")
            .writeText("- {id: F-KT-001}\n")
        val list = root.resolve("review/13.yaml")
        val ort = "ort: data/model/components/bsp-terminal.yaml:summary"

        fun with(text: String) = list.writeText(fixtures.resolve("13.yaml").readText().replaceFirst(ort, "ort: $text"))
        with("F-KT-001 und F-KT-389")
        assertEquals(listOf("Fakt F-KT-389 gibt es nicht in data/facts/"), check(root).map { it.message })
        with("F-KT-001")
        assertEquals(emptyList(), check(root))
        list.writeText(list.readText().replaceFirst("F-KT-001", "F-KT-389").replace("art: neu", "art: archiv"))
        assertEquals(emptyList(), check(root))
        with("F-KT-389")
        list.writeText(list.readText().replaceFirst("status: offen", "status: behoben").replaceFirst("nachweis: null", "nachweis: abc"))
        assertEquals(emptyList(), check(root))
    }

    @Test
    fun `fact ID check skips unreadable fact files, code reviews and IDs outside ort`() {
        val root = repo()
        val facts = root.resolve("data/facts").createDirectories()
        facts.resolve("q.yaml").writeText("- {id: F-KT-001}\n")
        val daten = root.resolve("review/13.yaml")
        val code = root.resolve("review/12.yaml")
        daten.writeText(daten.readText().replaceFirst("befund: ", "befund: F-KT-389 fehlt. "))
        code.writeText(code.readText().replaceFirst(Regex("ort: .*"), "ort: F-KT-389"))
        assertEquals(emptyList(), check(root))

        daten.writeText(daten.readText().replaceFirst(Regex("ort: .*"), "ort: F-KT-389"))
        assertEquals(1, check(root).size)
        facts.resolve("defekt.yaml").writeText("a: b: c\n")
        assertEquals(emptyList(), check(root))
    }
}
