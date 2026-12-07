package de.tiregelwerk.sync.ablauf.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.Fetcher
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.run
import de.tiregelwerk.sync.sourcescheck.umsetzung.ScopeSource
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourcesChecker
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.PrintStream
import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFails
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
        assertEquals(FindingType.NEW_VERSION, f.type)
        assertEquals("1.0.0" to "1.1.0", f.oldVersion to f.version)
        assertEquals("$host/docs/gemSpec/gemSpec_A/gemSpec_A_V1.1.0/", f.url)
    }

    @Test
    fun `gleiche Version mit anderem Hash ist geändert`() {
        page("docs/gemSpec/gemSpec_A/gemSpec_A_V1.0.0", "anderer Inhalt")
        val f = check().findings.single()
        assertEquals(FindingType.CHANGED, f.type)
        assertEquals("Version gleich, Hash weicht ab", f.note)
    }

    @Test
    fun `neue Dokumente und Release-Pakete werden gemeldet, Version nur für Dokumente`() {
        check()
        specs("gemSpec_A", "gemSpec_B")
        versions("gemSpec_B", "2.0.0")
        releases("ePA_1", "ePA_2")
        val findings = check().findings
        assertEquals(List(2) { FindingType.NEW_DOCUMENT }, findings.map { it.type })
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
        assertEquals(FindingType.REMOVED to "$host/releases/ePA_1/", f.type to f.url)
    }

    @Test
    fun `Abruffehler bei Quelle und Dokumentseite ist unklar`() {
        web.resolve("gemspec.gematik.de/docs/gemSpec/gemSpec_A/index.html").deleteExisting()
        web.resolve("gemspec.gematik.de/docs/gemSpec/gemSpec_A/gemSpec_A_V1.0.0/index.html").deleteExisting()
        val findings = check().findings
        assertEquals(List(2) { FindingType.UNCLEAR }, findings.map { it.type })
        assertTrue(findings.all { it.note!!.contains("404") })
    }

    @Test
    fun `neues Dokument ohne auflösbare Version ist unklar`() {
        check()
        specs("gemSpec_A", "gemSpec_B")
        page("docs/gemSpec/gemSpec_B", link("/docs/gemSpec/gemSpec_B/latest/", "latest"))
        val f = check().findings.single()
        assertEquals(FindingType.UNCLEAR, f.type)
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
        assertEquals("`a 'b' c`", UpdateText.codeSpan("a\n`b`‮ c"))
    }

    @Test
    fun `zu viele Funde werden gekürzt und bleiben ohne Kennung`() {
        val findings = (1..500).map { Finding(FindingType.REMOVED, "t$it", "$host/releases/${"x".repeat(200)}$it/") }
        val text = UpdateText.issue(findings, KnownKeys())!!
        assertTrue(text.length <= 65_536)
        assertContains(text, "weitere Funde")
        val written =
            UpdateText.MARKER
                .findAll(text)
                .map { it.groupValues[1] }
                .toSet()
        assertTrue(written.size < findings.size)
        assertContains(UpdateText.issue(findings, KnownKeys(all = written))!!, findings.first { it.key !in written }.key)
    }

    private fun knownFile(
        state: String,
        body: String,
    ): Path {
        val issue = mapOf("state" to state, "author" to mapOf("login" to "app/github-actions"), "body" to body)
        return root.resolve("issues.json").also { it.writeText(RunFiles.json.writeValueAsString(listOf(issue))) }
    }

    @Test
    fun `unklar gilt nur bei offenem Issue als gemeldet, andere Funde auch bei geschlossenem`() {
        versions("gemSpec_A", "1.1.0")
        web.resolve("gemspec.gematik.de/docs/gemSpec/gemSpec_A/gemSpec_A_V1.0.0/index.html").deleteExisting()
        val report = check()
        assertContains(report.headline(), "2 Funde (davon 1 unklar)")
        val first = output("issue.md").readText()

        check(knownFile("OPEN", first))
        assertFalse(output("issue.md").exists())

        check(knownFile("CLOSED", first))
        val again = output("issue.md").readText()
        assertContains(again, "**Unklar**")
        assertFalse(again.contains("Neue Version"))
    }

    @Test
    fun `--known wirkt auch über die Kommandozeile`() {
        versions("gemSpec_A", "1.1.0")
        check()
        val known = knownFile("OPEN", output("issue.md").readText())
        val args = listOf("check-updates", "--root", root.toString(), "--fixtures", web.toString(), "--known", known.toString())
        assertEquals(0, run(args, PrintStream(ByteArrayOutputStream()), System.err))
        assertFalse(output("issue.md").exists())
        assertContains(output("report.yaml").readText(), "type: neue-version")
    }

    @Test
    fun `unbrauchbare issues json bricht ab und nennt die Datei`() {
        for (content in listOf("", "{}", "kein json")) {
            val known = root.resolve("issues.json").also { it.writeText(content) }
            val error = assertFails { check(known) }
            assertContains(error.message!!, "issues.json")
        }
    }

    @Test
    fun `jede weitere Inhaltsänderung wird gemeldet, note ändert die Kennung nicht`() {
        page("docs/gemSpec/gemSpec_A/gemSpec_A_V1.0.0", "zweiter Stand")
        check()
        val known = knownFile("OPEN", output("issue.md").readText())
        page("docs/gemSpec/gemSpec_A/gemSpec_A_V1.0.0", "dritter Stand")
        check(known)
        assertContains(output("issue.md").readText(), "**Geändert**")

        val finding = Finding(FindingType.UNCLEAR, "t", "u", note = "HTTP 500")
        assertEquals(finding.key, finding.copy(note = "HTTP 503").key)
    }

    @Test
    fun `Version bleibt aus dem Vergleichsstand erhalten und steht bei entfallen als alte Version`() {
        check()
        specs("gemSpec_A", "gemSpec_B")
        versions("gemSpec_B", "2.0.0")
        check()
        output("catalog.yaml").copyTo(root.resolve("monitoring/catalog.yaml"), overwrite = true)

        check()
        val entry = RunFiles.yaml.readTree(output("catalog.yaml").toFile())["entries"].first { it["title"].asText() == "gemSpec_B" }
        assertEquals("2.0.0", entry["version"].asText())

        specs("gemSpec_A")
        val f = check().findings.single()
        assertEquals(FindingType.REMOVED to "2.0.0", f.type to f.oldVersion)
    }

    @Test
    fun `ungültige Links von Einstiegs- und Dokumentseiten stehen entschärft und einmal im Bericht`() {
        val broken = link("/kaputt eins`@team/", "x")
        page("docs/gemSpec", link("/docs/gemSpec/gemSpec_A/", "gemSpec_A") + broken)
        page("releases", link("$host/releases/ePA_1/", "ePA_1") + link("/kaputt zwei/", "x"))
        page(
            "docs/gemSpec/gemSpec_A",
            link("/docs/gemSpec/gemSpec_A/gemSpec_A_V1.0.0/", "1.0.0") + link("/kaputt drei/gemSpec_A_V9.0.0/", "x"),
        )
        val skipped = check().skippedLinks
        assertEquals(skipped.distinct(), skipped)
        assertEquals(listOf("eins", "zwei", "drei"), skipped.map { it.substringAfter("kaputt ").takeWhile(Char::isLetter) })
        val summary = output("summary.md").readText()
        assertContains(summary, "Übersprungene ungültige Links (3)")
        assertContains(summary, "- `/kaputt eins'@team/ auf $host/docs/gemSpec/`")
    }

    @Test
    fun `leere Einstiegsliste, Quelle ohne url und Abbruch im ersten Lauf`() {
        releases()
        assertThrows<IOException> { check() }
        assertFalse(root.resolve("monitoring/catalog.yaml").exists())

        releases("ePA_1")
        root.resolve("data/sources/b.yaml").writeText("id: b\n")
        assertContains(assertThrows<IllegalArgumentException> { check() }.message!!, "url fehlt")
        assertFalse(root.resolve("monitoring/catalog.yaml").exists())

        root.resolve("rules/discover.yaml").writeText("entryPages: []\n")
        assertContains(assertThrows<IOException> { check() }.message!!, "keine Einstiegsseiten")
    }

    @Test
    fun `defekte Dateien werden mit Namen gemeldet`() {
        root.resolve("data/sources/b.yaml").writeText("id: [\n")
        assertContains(assertThrows<IOException> { check() }.message!!, "b.yaml")
        root.resolve("monitoring").createDirectories()
        root.resolve("monitoring/catalog.yaml").writeText("entries: [\n")
        assertContains(assertThrows<IOException> { check() }.message!!, "catalog.yaml")
    }

    @Test
    fun `Quelle ohne versionierte URL wird nur per Hash geprüft, Release-Links zählen nur auf Release-Seiten`() {
        page("docs/plain", "Inhalt")
        val url = "$host/docs/plain/"
        root.resolve("data/sources/gemSpec_A.yaml").writeText("id: p\nurl: $url\nversion: \"1.0.0\"\n")
        page("docs/gemSpec", link("/docs/gemSpec/gemSpec_A/", "gemSpec_A") + link("$host/releases/nur_hier/", "nur_hier"))
        val findings = check().findings
        // ohne Version im Pfad und Titel: nur der Fund aus sources-check, keine Dokumentseite
        assertEquals(listOf(FindingType.UNCLEAR to url), findings.map { it.type to it.url })
        assertFalse(output("catalog.yaml").readText().contains("nur_hier"))
    }
}
