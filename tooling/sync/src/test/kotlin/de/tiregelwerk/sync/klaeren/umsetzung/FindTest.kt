package de.tiregelwerk.sync.klaeren.umsetzung

import de.tiregelwerk.sync.copyFixtureData
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `find` gegen ein Repo mit Beispieldaten, Vokabular und einem Remote, wie der Haupt-Checkout. */
class FindTest {
    @TempDir
    lateinit var tmp: Path

    private lateinit var repo: Path

    private val vocabulary = "terms:\n  - {term: Beispielterminal, aliasOnly: [BTX], forbidden: [Lesegerät]}\n"

    private fun git(
        dir: Path,
        vararg args: String,
    ) = SystemRunner.run(dir, listOf("git", "-c", "user.name=t", "-c", "user.email=t@t") + args).also { check(it.exit == 0) { it.err } }

    private fun publish(message: String) {
        git(repo, "add", "-A")
        git(repo, "commit", "-q", "-m", message)
        git(repo, "push", "-q", "origin", "main")
    }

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
        repo
            .resolve("rules")
            .createDirectories()
            .resolve("vocabulary.yaml")
            .writeText(vocabulary)
        publish("start")
    }

    private fun find(text: String) = Find().run(repo, text)

    private fun failure(text: String = "x") = assertThrows<IllegalArgumentException> { find(text) }.message!!

    @Test
    fun `liefert Belege und den Stand, Modus und Schnellpfad`() {
        val r = find("korrektur F-BSP-001")

        assertEquals("data/ entspricht origin/main", r.state)
        assertEquals("korrektur", r.mode)
        assertTrue(r.onlyIds)
        assertEquals(
            listOf("F-BSP-001"),
            r.evidence.facts
                .filter { it.named }
                .map { it.id },
        )
    }

    @Test
    fun `Schnellpfad nur mit Modus und bekannten Kennungen, ein leerer Satz und nur der Modus zählen auch`() {
        assertTrue(find("spec").onlyIds)
        assertTrue(find("").onlyIds)
        assertTrue(find("korrektur").onlyIds)
        assertTrue(find("korrektur bsp-terminal gemSpec_Beispiel").onlyIds)
        assertFalse(find("neu Beispielterminal").onlyIds)
        assertFalse(find("korrektur F-BSP-001 stimmt nicht").onlyIds)
        assertFalse(find("korrektur F-BSP-999").onlyIds)
        assertFalse(find("Beispielterminal").onlyIds)
        assertNull(find("Beispielterminal neu").mode)
    }

    @Test
    fun `geänderte, neue, gelöschte, gestagte und schon committete Dateien in data stoppen mit Abhilfe`() {
        val facts = repo.resolve("data/facts/gemSpec_Beispiel.yaml")
        facts.writeText("[]\n")
        assertContains(failure(), "data/facts/gemSpec_Beispiel.yaml")
        git(repo, "add", "-A")
        assertContains(failure(), "data/facts/gemSpec_Beispiel.yaml")
        git(repo, "reset", "-q", "--hard")
        repo.resolve("data/neu.txt").writeText("x\n")
        assertContains(failure(), "data/neu.txt")
        repo.resolve("data/neu.txt").toFile().delete()
        facts.toFile().delete()
        assertContains(failure(), "data/facts/gemSpec_Beispiel.yaml")
        git(repo, "checkout", "-q", "--", "data")
        facts.writeText("[]\n")
        git(repo, "commit", "-q", "-a", "-m", "lokal")

        val message = failure()

        assertContains(message, "weicht von origin/main ab")
        assertContains(message, "Abhilfe: git -C")
    }

    @Test
    fun `auch eine Änderung des Vokabulars stoppt`() {
        repo.resolve("rules/vocabulary.yaml").writeText("$vocabulary  - {term: Neu}\n")
        assertContains(failure(), "rules/vocabulary.yaml")
    }

    @Test
    fun `ist origin main nicht abrufbar, steht es im Stand, ohne je abgeholtes origin main bricht find ab`() {
        git(repo, "remote", "set-url", "origin", "${tmp.resolve("weg")}")
        val r = find("Beispielterminal")
        assertContains(r.state, "nicht abrufbar")
        assertEquals(
            listOf("bsp-terminal"),
            r.evidence.hits
                .map { it.entry.id }
                .distinct(),
        )

        val fresh = tmp.resolve("fresh").createDirectories()
        git(fresh, "init", "-q", "-b", "main")
        git(fresh, "remote", "add", "origin", "${tmp.resolve("weg")}")
        assertContains(
            assertThrows<IllegalArgumentException> { Find().run(fresh, "x") }.message!!,
            "origin/main fehlt und ist nicht abrufbar",
        )
    }

    @Test
    fun `find läuft nur im Haupt-Checkout`() {
        assertContains(
            assertThrows<IllegalArgumentException> { Find().run(repo.resolve("data"), "x") }.message!!,
            "ist nicht der Haupt-Checkout",
        )
    }

    @Test
    fun `Synonyme kommen aus rules vocabulary yaml`() {
        assertEquals(listOf(How.SYNONYM), find("Das Lesegerät").evidence.hits.map { it.how })
        assertEquals(listOf(How.SYNONYM), find("BTX").evidence.hits.map { it.how })
    }

    @Test
    fun `eine fehlende, kaputte oder unvollständige vocabulary yaml bricht mit Meldung ab`() {
        repo.resolve("rules/vocabulary.yaml").toFile().delete()
        publish("ohne")
        assertContains(failure(), "rules/vocabulary.yaml fehlt")
        repo.resolve("rules/vocabulary.yaml").writeText("terms: [\n")
        publish("kaputt")
        assertContains(failure(), "rules/vocabulary.yaml nicht lesbar")
        repo.resolve("rules/vocabulary.yaml").writeText("terms:\n  - {source: x}\n")
        publish("ohne term")
        assertContains(failure(), "jeder Eintrag unter terms braucht ein Feld term")
    }

    @Test
    fun `der Befehl find gibt YAML aus, bei Abweichung Exit 1, ohne text Exit 2`() {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code = run(listOf("find", "--root", "$repo", "--text", "korrektur bsp-terminal"), PrintStream(out), PrintStream(err))
        assertEquals(0, code, err.toString())
        val yaml = RunFiles.yaml.readTree(out.toString())
        assertEquals("korrektur", yaml["mode"].asText())
        assertTrue(yaml["onlyIds"].asBoolean())
        assertEquals("data/ entspricht origin/main", yaml["state"].asText())
        assertEquals("id", yaml["hits"][0]["how"].asText())
        assertEquals("component", yaml["hits"][0]["entry"]["kind"].asText())
        assertEquals("bestätigt", yaml["hits"][0]["entry"]["status"].asText())
        assertTrue(yaml.has("truncated") && yaml.has("links") && yaml.has("unrecognized"))

        repo.resolve("data/neu.txt").writeText("x\n")
        val err2 = ByteArrayOutputStream()
        assertEquals(1, run(listOf("find", "--root", "$repo", "--text", "x"), PrintStream(ByteArrayOutputStream()), PrintStream(err2)))
        assertContains(err2.toString(), "weicht von origin/main ab")
        assertEquals(2, run(listOf("find", "--root", "$repo"), PrintStream(ByteArrayOutputStream()), PrintStream(ByteArrayOutputStream())))
    }
}
