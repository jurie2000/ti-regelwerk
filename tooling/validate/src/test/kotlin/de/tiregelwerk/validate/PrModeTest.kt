package de.tiregelwerk.validate

import de.tiregelwerk.model.CatalogLoader
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.walk
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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

    private val schemaDir = Path.of("../../schema").toAbsolutePath().normalize()
    private val today = java.time.LocalDate.parse("2026-12-01")
    private val bumpedZugang = "revision: 2\nlastChange: { type: korrektur, date: 2026-12-02, note: \"Lücke: Statusmeldung ergänzt.\" }"

    /** Ein neuer Fakt [id] mit [type] und der Eintrag `bsp-zugang` mit [basedOn] und [entryTail] (revision und lastChange). */
    private fun gapFill(
        id: String = "F-BSP-004",
        type: String = "korrektur",
        basedOn: String = "F-BSP-002, F-BSP-004",
        entryTail: String = bumpedZugang,
        source: String = "gemSpec_Beispiel",
    ): Path {
        val dir = repo()
        val file = dir.resolve(facts)
        file.writeText(
            file.readText() +
                "- id: $id\n  source: $source\n  section: \"4.4\"\n" +
                "  statement: Das Terminal meldet seinen Status an den Zugang.\n  revision: 1\n" +
                "  lastChange: { type: $type, date: 2026-12-02, note: \"Lücke: Statusmeldung fehlte.\" }\n",
        )
        edit(
            dir,
            zugang,
            "basedOn: [F-BSP-002]\nstatus: bestätigt\nvalidFrom: 2020-01-01\nrevision: 1\nlastChange: { type: neu, date: 2026-11-28 }",
            "basedOn: [$basedOn]\nstatus: bestätigt\nvalidFrom: 2020-01-01\n$entryTail",
        )
        return dir
    }

    private fun validate(dir: Path) = Validator.validate(dir, schemaDir, today)

    @Test
    fun `a gap fill passes, a new fact with korrektur plus an entry that takes its id into basedOn`() {
        val dir = gapFill()
        assertEquals(emptyList(), PrMode.check(dir, "main"))
        assertEquals(emptyList(), validate(dir))
    }

    @Test
    fun `a new fact must carry the type of the pr, spec or neu next to korrektur entries is an error`() {
        listOf("spec", "neu").forEach {
            val findings = PrMode.check(gapFill(type = it), "main")
            assertTrue(
                findings.any { f ->
                    f.field == "lastChange" &&
                        f.file == facts &&
                        "Neuer Fakt F-BSP-004 hat den Typ $it" in f.message &&
                        f.severity == Severity.ERROR
                },
                "$it: $findings",
            )
        }
    }

    @Test
    fun `a new untracked file is checked like a changed one`() {
        val dir = repo()
        edit(
            dir,
            zugang,
            "basedOn: [F-BSP-002]\nstatus: bestätigt\nvalidFrom: 2020-01-01\nrevision: 1\nlastChange: { type: neu, date: 2026-11-28 }",
            "basedOn: [F-BSP-002]\nstatus: bestätigt\nvalidFrom: 2020-01-01\n$bumpedZugang",
        )
        val fresh = "data/facts/gemSpec_Neu.yaml"
        dir.resolve(fresh).writeText(
            "- id: F-BSP-004\n  source: gemSpec_Beispiel\n  section: \"4.4\"\n" +
                "  statement: Das Terminal meldet seinen Status an den Zugang.\n" +
                "  revision: 1\n  lastChange: { type: neu, date: 2026-12-02 }\n",
        )
        val findings = PrMode.check(dir, "main")
        assertTrue(
            findings.any { it.file == fresh && "Neuer Fakt F-BSP-004 hat den Typ neu" in it.message && it.severity == Severity.ERROR },
            "$findings",
        )
    }

    @Test
    fun `a deleted file and an ignored new file are not checked`() {
        val dir = repo()
        Files.delete(dir.resolve(terminal))
        dir.resolve(".gitignore").writeText("data/facts/ignored.yaml\n")
        dir.resolve("data/facts/ignored.yaml").writeText("- id: F-X-1\n  lastChange: { type: neu }\n")
        assertEquals(emptyList(), PrMode.check(dir, "main"))
    }

    @Test
    fun `an unknown base fails with the git message`() {
        val e = assertFailsWith<IllegalStateException> { PrMode.check(repo(), "gibt-es-nicht") }
        assertTrue("merge-base" in e.message!!, e.message)
    }

    @Test
    fun `a new fact next to a spec pr must carry spec, and a pr without changed entries is not checked`() {
        val spec = gapFill(entryTail = "revision: 2\nlastChange: { type: spec, date: 2026-12-02, note: Neue Fassung. }")
        assertTrue(PrMode.check(spec, "main").any { "Neuer Fakt F-BSP-004 hat den Typ korrektur" in it.message })
        assertEquals(
            emptyList(),
            PrMode.check(
                gapFill(type = "spec", entryTail = "revision: 2\nlastChange: { type: spec, date: 2026-12-02, note: Neue Fassung. }"),
                "main",
            ),
        )
        val onlyFact = repo()
        val file = onlyFact.resolve(facts)
        file.writeText(
            file.readText() +
                "- id: F-BSP-004\n  source: gemSpec_Beispiel\n  section: \"4.4\"\n  statement: Ein Terminal meldet Status.\n  revision: 1\n  lastChange: { type: neu, date: 2026-12-02 }\n",
        )
        assertEquals(emptyList(), PrMode.check(onlyFact, "main"))
    }

    @Test
    fun `an entry that takes a new id into basedOn without raising revision is an error`() {
        val dir = gapFill(entryTail = "revision: 1\nlastChange: { type: neu, date: 2026-11-28 }")
        assertTrue(PrMode.check(dir, "main").any { it.file == zugang && it.field == "revision" && it.severity == Severity.ERROR })
    }

    @Test
    fun `the validator rejects an unknown fact id in basedOn, a wrong id form, a duplicate id and an unknown source`() {
        assertTrue(validate(gapFill(basedOn = "F-BSP-002, F-BSP-099")).isNotEmpty(), "unbekannte Fakt-ID")
        assertTrue(validate(gapFill(id = "F-BSP-4", basedOn = "F-BSP-002")).isNotEmpty(), "falsche ID-Form")
        assertTrue(validate(gapFill(id = "F-BSP-002", basedOn = "F-BSP-002")).isNotEmpty(), "doppelte ID")
        assertTrue(validate(gapFill(source = "gemSpec_Unbekannt")).isNotEmpty(), "unbekannte Quelle")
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

    @Test
    fun `basedOnIds nennt basedOn, die der älteren Stände und die der Schritte`() {
        val node =
            CatalogLoader.yaml.readTree(
                "id: x\nbasedOn: [F-A-1]\nprevious:\n  - {validFrom: 2020-01-01, basedOn: [F-B-1, F-A-1]}\nsteps:\n  - {basedOn: [F-C-1]}\n",
            )
        assertEquals(listOf("F-A-1", "F-B-1", "F-A-1", "F-C-1"), PrMode.basedOnIds(node))
        assertEquals(emptyList(), PrMode.basedOnIds(CatalogLoader.yaml.readTree("id: y\n")))
    }

    @Test
    fun `entries liest eine Liste und einen einzelnen Eintrag nach ID`() {
        assertEquals(setOf("a", "b"), PrMode.entries("- id: a\n- id: b\n").keys)
        assertEquals(setOf("c"), PrMode.entries("id: c\n").keys)
    }
}
