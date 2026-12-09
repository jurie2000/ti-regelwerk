package de.tiregelwerk.sync.klaeren.umsetzung

import de.tiregelwerk.sync.copyFixtureData
import de.tiregelwerk.sync.gemeinsam.umsetzung.SystemRunner
import de.tiregelwerk.sync.run
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** `find` gegen ein Repo mit Beispieldaten und einem Remote, wie der Haupt-Checkout. */
class FindTest {
    @TempDir
    lateinit var tmp: Path

    private lateinit var repo: Path

    private fun git(
        dir: Path,
        vararg args: String,
    ) = SystemRunner.run(dir, listOf("git", "-c", "user.name=t", "-c", "user.email=t@t") + args).also { check(it.exit == 0) { it.err } }

    @BeforeEach
    fun setup() {
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false), "git fehlt")
        repo = tmp.resolve("repo").createDirectories()
        val origin = tmp.resolve("origin.git").createDirectories()
        git(origin, "init", "-q", "--bare")
        git(repo, "init", "-q", "-b", "main")
        git(repo, "remote", "add", "origin", "$origin")
        git(repo, "config", "core.excludesFile", "/dev/null")
        copyFixtureData(repo)
        git(repo, "add", ".")
        git(repo, "commit", "-q", "-m", "start")
        git(repo, "push", "-q", "origin", "main")
    }

    private fun find(text: String) = Find().run(repo, text)

    private fun failure(text: String = "x") = assertThrows<IllegalArgumentException> { find(text) }.message!!

    @Test
    fun `liefert Belege und den Stand, Modus und Schnellpfad`() {
        val r = find("korrektur F-BSP-001")

        assertEquals("data/ entspricht origin/main", r.state)
        assertEquals("korrektur", r.mode)
        assertTrue(r.onlyIds)
        assertEquals(listOf("F-BSP-001"), r.facts.filter { it.named }.map { it.id })
    }

    @Test
    fun `Schnellpfad nur mit Modus und bekannten Kennungen, ein leerer Satz zählt auch`() {
        assertTrue(find("spec").onlyIds)
        assertTrue(find("").onlyIds)
        assertTrue(find("korrektur bsp-terminal gemSpec_Beispiel").onlyIds)
        assertFalse(find("neu Beispielterminal").onlyIds)
        assertFalse(find("korrektur F-BSP-001 stimmt nicht").onlyIds)
        assertFalse(find("Beispielterminal").onlyIds)
        assertEquals(null, find("Beispielterminal").mode)
    }

    @Test
    fun `geänderte oder neue Dateien in data stoppen mit Abhilfe`() {
        repo.resolve("data/facts/gemSpec_Beispiel.yaml").writeText("[]\n")
        assertContains(failure(), "data/facts/gemSpec_Beispiel.yaml")
        git(repo, "checkout", "-q", "--", "data")
        repo.resolve("data/neu.txt").writeText("x\n")

        val message = failure()

        assertContains(message, "find: data/ im Haupt-Checkout")
        assertContains(message, "data/neu.txt")
        assertContains(message, "Abhilfe: git -C")
    }

    @Test
    fun `ist origin main nicht abrufbar, steht es im Stand und die Suche läuft`() {
        git(repo, "remote", "set-url", "origin", "${tmp.resolve("weg")}")

        val r = find("Beispielterminal")

        assertContains(r.state, "nicht abrufbar")
        assertEquals(listOf("bsp-terminal"), r.hits.map { it.entry.id }.distinct())
    }

    @Test
    fun `Synonyme kommen aus rules vocabulary yaml, ohne die Datei gibt es keine`() {
        repo.resolve("rules").createDirectories().resolve("vocabulary.yaml").writeText(
            "terms:\n  - {term: Beispielterminal, aliasOnly: [BTX], forbidden: [Lesegerät]}\n  - {source: x}\n",
        )
        git(repo, "add", ".")
        git(repo, "commit", "-q", "-m", "vokabular")
        git(repo, "push", "-q", "origin", "main")

        assertEquals(listOf("synonym"), find("Das Lesegerät").hits.map { it.how })
        assertEquals(listOf("synonym"), find("BTX").hits.map { it.how })
        git(repo, "rm", "-q", "-r", "rules")
        git(repo, "commit", "-q", "-m", "ohne")
        git(repo, "push", "-q", "origin", "main")
        assertEquals(emptyList(), find("Das Lesegerät").hits)
    }

    @Test
    fun `der Befehl find gibt YAML aus, bei Abweichung Exit 1, ohne text Exit 2`() {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code = run(listOf("find", "--root", "$repo", "--text", "Beispielterminal"), PrintStream(out), PrintStream(err))
        assertEquals(0, code, err.toString())
        assertContains(out.toString(), "state: data/ entspricht origin/main")
        assertContains(out.toString(), "id: bsp-terminal")

        repo.resolve("data/neu.txt").writeText("x\n")
        val err2 = ByteArrayOutputStream()
        assertEquals(1, run(listOf("find", "--root", "$repo", "--text", "x"), PrintStream(ByteArrayOutputStream()), PrintStream(err2)))
        assertContains(err2.toString(), "weicht von origin/main ab")
        assertEquals(2, run(listOf("find", "--root", "$repo"), PrintStream(ByteArrayOutputStream()), PrintStream(ByteArrayOutputStream())))
    }
}
