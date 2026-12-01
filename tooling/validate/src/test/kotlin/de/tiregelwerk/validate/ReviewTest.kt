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

    /** Ändert [file] in review/ und erwartet genau eine Meldung, die [text] enthält. */
    private fun broken(
        file: String,
        old: String,
        new: String,
        text: String,
    ) {
        val root = repo()
        val path = root.resolve("review/$file")
        assertTrue(old in path.readText(), "Fixture enthält '$old' nicht")
        path.writeText(path.readText().replace(old, new))
        val findings = check(root)
        assertEquals(1, findings.size, "$findings")
        assertTrue(findings.single().file == "review/$file" && text in findings.single().toString(), "keine Meldung '$text' in $findings")
    }

    @Test
    fun `valid code and data review lists give no finding`() = assertEquals(emptyList(), check(repo()))

    @Test
    fun `repo without review directory gives no finding`() = assertEquals(emptyList(), check(Files.createTempDirectory("leer")))

    @Test
    fun `schema rejects unknown values and missing fields`() {
        broken("13.yaml", "schwere: niedrig", "schwere: info", "schwere")
        broken("13.yaml", "sicht: einheitlichkeit\n    schwere", "sicht: stil\n    schwere", "sicht")
        broken("13.yaml", "status: offen", "status: vertagt", "status")
        broken("12.yaml", "    fix: \"Redirects abschalten und jedes Ziel gegen die Host-Allowlist prüfen\"\n", "", "fix")
        broken("13.yaml", "id: B-01", "id: X-1", "id")
        broken("12.yaml", "pr: 12", "pr: zwölf", "pr")
    }

    @Test
    fun `every view of the type is answered exactly once`() {
        broken("12.yaml", "  - sicht: clean-code\n    ergebnis: geprueft\n", "", "Sicht clean-code fehlt")
        broken(
            "13.yaml",
            "  - sicht: llm\n    ergebnis: geprueft\n",
            "  - sicht: llm\n    ergebnis: geprueft\n  - sicht: belege\n    ergebnis: geprueft\n",
            "Sicht belege doppelt",
        )
        broken(
            "13.yaml",
            "  - sicht: llm\n    ergebnis: geprueft\n",
            "  - sicht: llm\n    ergebnis: geprueft\n  - sicht: tests\n    ergebnis: geprueft\n",
            "Sicht tests gehört nicht zu typ daten",
        )
    }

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
    fun `status and proof fit together`() {
        broken("12.yaml", "nachweis: abc1234", "nachweis: null", "Status behoben braucht einen Nachweis")
        broken("12.yaml", "nachweis: abc1234", "nachweis: \" \"", "Status behoben braucht einen Nachweis")
        broken("13.yaml", "nachweis: null", "nachweis: abc1234", "Status offen, aber Nachweis gesetzt")
    }

    @Test
    fun `file name, type and kind fit together`() {
        broken("12.yaml", "pr: 12", "pr: 14", "passt nicht zum Dateinamen 12.yaml")
        broken("12.yaml", "art: tooling", "art: spec", "'spec' passt nicht zu typ code")
        broken("13.yaml", "art: neu", "art: tooling", "'tooling' passt nicht zu typ daten")
        broken(
            "13.yaml",
            "    nachweis: null\n",
            "    nachweis: null\n  - id: B-01\n    sicht: llm\n    schwere: niedrig\n    ort: x\n    regel: x\n    befund: x\n" +
                "    fix: x\n    status: offen\n    nachweis: null\n",
            "ID B-01 doppelt",
        )
    }

    @Test
    fun `unreadable file is reported`() = broken("13.yaml", "pr: 13", "pr: [13", "nicht lesbar")

    @Test
    fun `main reports review findings and fails`() {
        val root = repo()
        Path.of("../../schema").toAbsolutePath().normalize().let { s ->
            root.resolve("schema").createDirectories().also { Files.copy(s.resolve("review.json"), it.resolve("review.json")) }
        }
        root.resolve("review/12.yaml").let { it.writeText(it.readText().replace("nachweis: abc1234", "nachweis: null")) }
        val out = ByteArrayOutputStream()
        assertEquals(1, run(arrayOf(root.toString()), PrintStream(out)))
        assertTrue("review/12.yaml:befunde[B-01].nachweis: Status behoben braucht einen Nachweis" in out.toString(), out.toString())
    }
}
