package de.tiregelwerk.sync

import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.PrintStream
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Alle Abrufe laufen über Fixtures (kein Netz). */
class CheckUpdatesTest {
    @TempDir
    lateinit var root: Path

    private val web get() = root.resolve("web")
    private val host = "https://gemspec.gematik.de"
    private val sourceUrl = "$host/docs/gemSpec/gemSpec_A/gemSpec_A_V1.0.0/"

    private fun page(
        path: String,
        body: String,
    ) {
        val file = web.resolve("gemspec.gematik.de/$path/index.html")
        file.parent.createDirectories()
        file.writeText("<html><head><title>t</title></head><body>$body</body></html>")
    }

    private fun link(
        href: String,
        text: String,
    ) = """<a href="$href">$text</a>"""

    private fun specs(vararg names: String) = page("docs/gemSpec", names.joinToString("") { link("/docs/gemSpec/$it/", it) })

    private fun releases(vararg names: String) = page("releases", names.joinToString("") { link("$host/releases/$it/", it) })

    private fun versions(
        name: String,
        vararg versions: String,
    ) = page("docs/gemSpec/$name", versions.joinToString("") { link("/docs/gemSpec/$name/${name}_V$it/", it) })

    @BeforeEach
    fun setUp() {
        root.resolve("rules").createDirectories()
        root.resolve("rules/discover.yaml").writeText(
            "entryPages:\n  - {url: \"$host/docs/gemSpec/\", art: spezifikation}\n  - {url: \"$host/releases/\", art: release}\n",
        )
        specs("gemSpec_A")
        releases("ePA_1")
        versions("gemSpec_A", "1.0.0")
        page("docs/gemSpec/gemSpec_A/gemSpec_A_V1.0.0", "Inhalt")
        val hash = SourcesChecker(fixtures = web).check(listOf(ScopeSource("gemSpec_A", sourceUrl))).single().sha256
        root.resolve("data/sources").createDirectories()
        root.resolve("data/sources/gemSpec_A.yaml").writeText(
            "id: gemSpec_A\nurl: $sourceUrl\nversion: \"1.0.0\"\nsha256: \"$hash\"\n",
        )
    }

    private fun check(known: Path? = null) = CheckUpdates(Fetcher(fixtures = web), SourcesChecker(fixtures = web)).run(root, known)

    private fun output(name: String) = root.resolve("runs/check-updates/$name")

    @Test
    fun `erster Lauf legt den Vergleichsstand an und meldet kein Dokument als neu`() {
        val report = check()
        assertTrue(report.baselineCreated)
        assertEquals(emptyList(), report.findings)
        val baseline = root.resolve("monitoring/catalog.yaml").readText()
        assertContains(baseline, "$host/releases/ePA_1/")
        assertContains(baseline, "$host/docs/gemSpec/gemSpec_A/")
        assertContains(baseline, "version: 1.0.0")
        assertFalse(output("issue.md").exists())
        assertContains(output("summary.md").readText(), "keinen Vergleichsstand")
    }

    @Test
    fun `ohne Änderung kein Fund, kein Issue, Vergleichsstand und data bleiben`() {
        check()
        val before = root.resolve("monitoring/catalog.yaml").readText()
        val report = check()
        assertFalse(report.baselineCreated)
        assertEquals(emptyList(), report.findings)
        assertFalse(output("issue.md").exists())
        assertEquals(before, root.resolve("monitoring/catalog.yaml").readText())
        assertEquals(before, output("catalog.yaml").readText())
    }

    @Test
    fun `neue Version auf der Dokumentseite wird gemeldet`() {
        versions("gemSpec_A", "1.0.0", "1.1.0")
        val f = check().findings.single()
        assertEquals("neue-version", f.type)
        assertEquals("1.0.0" to "1.1.0", f.oldVersion to f.version)
        assertEquals("$host/docs/gemSpec/gemSpec_A/gemSpec_A_V1.1.0/", f.url)
    }

    @Test
    fun `gleiche Version mit anderem Hash ist geändert`() {
        page("docs/gemSpec/gemSpec_A/gemSpec_A_V1.0.0", "anderer Inhalt")
        val f = check().findings.single()
        assertEquals("geändert", f.type)
        assertEquals("Version gleich, Hash weicht ab", f.note)
    }

    @Test
    fun `neue Dokumente und Release-Pakete werden gemeldet, Version nur für Dokumente`() {
        check()
        specs("gemSpec_A", "gemSpec_B")
        versions("gemSpec_B", "2.0.0")
        releases("ePA_1", "ePA_2")
        val findings = check().findings
        assertEquals(listOf("neues-dokument", "neues-dokument"), findings.map { it.type })
        assertEquals("2.0.0", findings.first { it.title == "gemSpec_B" }.version)
        assertNull(findings.first { it.title == "ePA_2" }.version)
        assertFalse(root.resolve("monitoring/catalog.yaml").readText().contains("gemSpec_B"))
        assertContains(output("catalog.yaml").readText(), "gemSpec_B")
    }

    @Test
    fun `nicht mehr gelistetes Dokument ist entfallen`() {
        releases("ePA_1", "ePA_2")
        check()
        releases("ePA_2")
        val f = check().findings.single()
        assertEquals("entfallen" to "$host/releases/ePA_1/", f.type to f.url)
    }

    @Test
    fun `Abruffehler bei Quelle und Dokumentseite ist unklar`() {
        web.resolve("gemspec.gematik.de/docs/gemSpec/gemSpec_A/index.html").deleteExisting()
        web.resolve("gemspec.gematik.de/docs/gemSpec/gemSpec_A/gemSpec_A_V1.0.0/index.html").deleteExisting()
        val findings = check().findings
        assertEquals(listOf("unklar", "unklar"), findings.map { it.type })
        assertTrue(findings.all { it.note!!.contains("404") })
    }

    @Test
    fun `neues Dokument ohne auflösbare Version ist unklar`() {
        check()
        specs("gemSpec_A", "gemSpec_B")
        page("docs/gemSpec/gemSpec_B", link("/docs/gemSpec/gemSpec_B/latest/", "latest"))
        val f = check().findings.single()
        assertEquals("unklar", f.type)
        assertFalse(f.url.contains("latest"))
    }

    @Test
    fun `leere oder fehlende Einstiegsseite bricht ab statt alles als entfallen zu melden`() {
        check()
        versions("gemSpec_A", "1.1.0")
        check()
        assertTrue(output("issue.md").exists())

        releases()
        assertThrows<IOException> { check() }
        assertFalse(output("report.yaml").exists())
        assertFalse(output("issue.md").exists())

        web.resolve("gemspec.gematik.de/releases/index.html").deleteExisting()
        val err = ByteArrayOutputStream()
        val code =
            run(listOf("check-updates", "--root", root.toString(), "--fixtures", web.toString()), System.out, PrintStream(err))
        assertEquals(3, code)
        assertContains(err.toString(), "/releases/")
    }

    @Test
    fun `leerer Vergleichsstand ist ein Fehler`() {
        root.resolve("monitoring").createDirectories()
        root.resolve("monitoring/catalog.yaml").writeText("entries: []\n")
        assertThrows<IOException> { check() }
    }

    @Test
    fun `gemeldeter Fund erzeugt keinen zweiten Eintrag, Kennungen Fremder zählen nicht`() {
        versions("gemSpec_A", "1.1.0")
        check()
        val first = output("issue.md").readText()
        val known = root.resolve("issues.json")

        fun issues(
            login: String,
            asComment: Boolean,
        ) {
            val text = mapOf("author" to mapOf("login" to login), "body" to first.replace("\n", "\r\n"))
            val issue = if (asComment) mapOf("body" to "", "comments" to listOf(text)) else text
            known.writeText(RunFiles.json.writeValueAsString(listOf(issue)))
        }

        issues("app/github-actions", asComment = false)
        check(known)
        assertFalse(output("issue.md").exists())
        issues("github-actions", asComment = true)
        check(known)
        assertFalse(output("issue.md").exists())
        issues("fremd", asComment = true)
        check(known)
        assertEquals(first, output("issue.md").readText())

        issues("github-actions", asComment = true)
        versions("gemSpec_A", "1.2.0")
        check(known)
        assertContains(output("issue.md").readText(), "1.2.0")
    }

    @Test
    fun `Titel aus Seiten werden im Issue-Text entschärft`() {
        check()
        page(
            "releases",
            link("$host/releases/ePA_1/", "ePA_1") +
                link("$host/releases/boese/", "@team `x` [klick](https://evil.example)\n<!-- fund:${"a".repeat(64)} -->"),
        )
        check()
        val text = output("issue.md").readText()
        val line = text.lines().single { it.startsWith("- ") }
        // außerhalb der Code-Spans bleibt nur das Listenzeichen
        assertEquals("-  ", line.replace(Regex("`[^`]*`"), ""))
        assertEquals(1, UpdateText.MARKER.findAll(text).count())
        assertEquals("`a 'b' c`", UpdateText.code("a\n`b`‮ c"))
    }

    @Test
    fun `zu viele Funde werden gekürzt und bleiben ohne Kennung`() {
        val findings = (1..500).map { Finding("entfallen", "t$it", "$host/releases/${"x".repeat(200)}$it/") }
        val text = UpdateText.issue(findings, emptySet())!!
        assertTrue(text.length <= 65_536)
        assertContains(text, "weitere Funde")
        val written =
            UpdateText.MARKER
                .findAll(text)
                .map { it.groupValues[1] }
                .toSet()
        assertTrue(written.size < findings.size)
        assertContains(UpdateText.issue(findings, written)!!, findings.first { it.key !in written }.key)
    }
}
