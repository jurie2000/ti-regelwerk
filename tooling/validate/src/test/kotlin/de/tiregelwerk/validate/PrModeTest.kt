package de.tiregelwerk.validate

import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.walk
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PrModeTest {
    private val fixtures = Path.of("../model/src/test/resources/fixtures").toAbsolutePath().normalize()
    private val zugang = "data/model/components/bsp-zugang.yaml"
    private val terminal = "data/model/components/bsp-terminal.yaml"
    private val facts = "data/facts/gemSpec_Beispiel.yaml"

    private fun git(
        dir: Path,
        vararg args: String,
    ) {
        val p =
            ProcessBuilder(
                "git",
                "-c",
                "user.name=t",
                "-c",
                "user.email=t@t",
                *args,
            ).directory(dir.toFile()).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertEquals(0, p.waitFor(), out)
    }

    /** Temporäres Git-Repo mit den Fixtures als Basis-Commit auf `main`. */
    private fun repo(): Path {
        val dir = Files.createTempDirectory("prrepo")
        fixtures.walk().filter { Files.isRegularFile(it) }.forEach {
            val target = dir.resolve(it.relativeTo(fixtures).toString())
            Files.createDirectories(target.parent)
            it.copyTo(target)
        }
        git(dir, "init", "-q", "-b", "main")
        git(dir, "add", ".")
        git(dir, "commit", "-q", "-m", "base")
        git(dir, "switch", "-q", "-c", "pr")
        return dir
    }

    private fun edit(
        dir: Path,
        file: String,
        old: String,
        new: String,
    ) {
        val p = dir.resolve(file)
        assertTrue(old in p.readText())
        p.writeText(p.readText().replace(old, new))
    }

    @Test
    fun `unchanged repo gives no finding`() = assertEquals(emptyList(), PrMode.check(repo(), "main"))

    @Test
    fun `changed file without higher revision is an error, with bump it passes`() {
        val dir = repo()
        edit(dir, zugang, "summary: Spricht über SICCT mit dem Terminal.", "summary: Spricht per SICCT mit dem Terminal.")
        val findings = PrMode.check(dir, "main")
        assertTrue(findings.any { it.file == zugang && it.field == "revision" && it.severity == Severity.ERROR }, "$findings")

        edit(
            dir,
            zugang,
            "revision: 1\nlastChange: { type: neu, date: 2026-11-28 }",
            "revision: 2\nlastChange: { type: korrektur, date: 2026-12-02, note: Wortwahl. }",
        )
        assertEquals(emptyList(), PrMode.check(dir, "main"))
    }

    @Test
    fun `pr mixing spec and korrektur is an error`() {
        val dir = repo()
        edit(
            dir,
            zugang,
            "revision: 1\nlastChange: { type: neu, date: 2026-11-28 }",
            "revision: 2\nlastChange: { type: korrektur, date: 2026-12-02, note: Fehler. }",
        )
        edit(
            dir,
            "data/model/rules/bsp-ein-zugang-je-terminal.yaml",
            "revision: 1\nlastChange: { type: neu, date: 2026-11-28 }",
            "revision: 2\nlastChange: { type: spec, date: 2026-12-02, note: Neue Frist. }",
        )
        val findings = PrMode.check(dir, "main")
        assertTrue(findings.any { it.field == "lastChange" && "mischt" in it.message && it.severity == Severity.ERROR }, "$findings")
    }

    @Test
    fun `a gap fill is a valid korrektur pr, new fact plus entry with an added basedOn`() {
        val dir = repo()
        val file = dir.resolve(facts)
        file.writeText(
            file.readText() +
                "- id: F-BSP-004\n  source: gemSpec_Beispiel\n  section: \"4.4\"\n" +
                "  statement: Das Terminal meldet seinen Status an den Zugang.\n  revision: 1\n" +
                "  lastChange: { type: korrektur, date: 2026-12-02, note: \"Lücke: Statusmeldung fehlte.\" }\n",
        )
        edit(
            dir,
            zugang,
            "basedOn: [F-BSP-002]\nstatus: bestätigt\nvalidFrom: 2020-01-01\nrevision: 1\nlastChange: { type: neu, date: 2026-11-28 }",
            "basedOn: [F-BSP-002, F-BSP-004]\nstatus: bestätigt\nvalidFrom: 2020-01-01\nrevision: 2\nlastChange: { type: korrektur, date: 2026-12-02, note: \"Lücke: Statusmeldung ergänzt.\" }",
        )

        assertEquals(emptyList(), PrMode.check(dir, "main"))
        assertEquals(
            emptyList(),
            Validator.validate(dir, Path.of("../../schema").toAbsolutePath().normalize(), java.time.LocalDate.parse("2026-12-01")),
        )
    }

    @Test
    fun `fact korrektur hints at entries based on it until they are bumped`() {
        val dir = repo()
        edit(
            dir,
            facts,
            "statement: Ein Beispielterminal ist gleichzeitig nur mit einem Zugang gepairt.\n  revision: 1\n  lastChange: { type: neu, date: 2026-11-28 }",
            "statement: Ein Beispielterminal ist gleichzeitig nur mit genau einem Zugang gepairt.\n  revision: 2\n  lastChange: { type: korrektur, date: 2026-12-02, note: Präzisiert. }",
        )
        val hints = PrMode.check(dir, "main").filter { it.severity == Severity.HINT }
        assertEquals(setOf(terminal, "data/model/rules/bsp-ein-zugang-je-terminal.yaml"), hints.map { it.file }.toSet())

        edit(dir, terminal, "revision: 2\nlastChange:\n  type: spec", "revision: 3\nlastChange:\n  type: korrektur")
        val after = PrMode.check(dir, "main").filter { it.severity == Severity.HINT }
        assertEquals(listOf("data/model/rules/bsp-ein-zugang-je-terminal.yaml"), after.map { it.file })
    }
}
