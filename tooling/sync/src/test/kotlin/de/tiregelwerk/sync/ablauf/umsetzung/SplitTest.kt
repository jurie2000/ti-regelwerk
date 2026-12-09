package de.tiregelwerk.sync.ablauf.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.run
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Issue #67: ein Lauf lässt sich nach Quellen teilen. */
class SplitTest {
    @TempDir
    lateinit var root: Path

    private lateinit var from: Path

    private fun write(
        name: String,
        text: String,
    ) = from.resolve(name).writeText(text)

    private fun read(name: String) = root.resolve("runs/b/$name").readText()

    @BeforeEach
    fun setup() {
        from = root.resolve("runs/a").also { it.createDirectories() }
        for ((source, req) in listOf("s_KT" to "A_1", "s_KON" to "A_2")) {
            from.resolve("text/$source").createDirectories()
            write("text/$source/requirements.yaml", "requirements:\n  - {id: $req, section: \"1\", title: T}\n")
        }
        write("auftrag.yaml", "mode: neu\n")
        write("candidates.yaml", "- {id: K-1, source: s_KT, section: \"4.10\"}\n- {id: K-2, source: s_KON}\n")
        write("verified.yaml", "- {candidate: K-1, reason: \"a: b\"}\n- {candidate: K-2}\n")
        write("located.yaml", "results:\n  - {candidate: K-1}\n  - {candidate: K-2}\n")
        write("sources.yaml", "sources:\n  - {id: s_KT}\n  - {id: s_KON}\n")
        write("scope.yaml", "mode: neu\nsources:\n  - {id: s_KT}\n  - {id: s_KON}\nentries: []\nnewSources: [s_KT, s_KON]\n")
        write("selection.yaml", "selected:\n  - {url: \"https://x/s_KT/v/\"}\n  - {url: \"https://x/s_KON/v/\"}\n")
        write(
            "coverage.yaml",
            "read:\n  - {source: s_KT}\n  - {source: s_KON}\nrejected:\n  - {id: A_1}\n  - {id: A_2}\n" +
                "rejectedText:\n  - {source: s_KT, section: \"2\"}\n  - {source: s_KON, section: \"2\"}\n",
        )
        write(
            "fact-ids.yaml",
            "prefixes: {s_KT: KT, s_KON: KON}\nproposedPrefixes: {s_KON: KON}\n" +
                "ids:\n  - {candidate: K-1, source: s_KT}\n  - {candidate: K-2, source: s_KON}\n",
        )
        write("proposal.md", "alt")
        write("state.json", "{}")
    }

    @Test
    fun `neuer Lauf enthält nur die gewählte Quelle, der alte bleibt`() {
        val before = from.resolve("candidates.yaml").readText()
        assertEquals(1, Split.run(root, "a", "b", setOf("s_KT")))
        listOf(
            "candidates.yaml",
            "verified.yaml",
            "located.yaml",
            "sources.yaml",
            "scope.yaml",
            "coverage.yaml",
            "fact-ids.yaml",
        ).forEach {
            val text = read(it)
            assertFalse("K-2" in text || "s_KON" in text || "A_2" in text, "$it: $text")
        }
        assertTrue("K-1" in read("fact-ids.yaml") && "s_KT: KT" in read("fact-ids.yaml"))
        assertTrue("A_1" in read("coverage.yaml"))
        val selection = RunFiles.yaml.readTree(read("selection.yaml"))
        assertEquals(listOf("https://x/s_KT/v/"), selection["selected"].map { it["url"].asText() })
        assertEquals(
            listOf("https://x/s_KON/v/" to "Gehört zu einem anderen Teil-Lauf."),
            selection["excluded"].map { it["url"].asText() to it["reason"].asText() },
            "die Quelle des anderen Teil-Laufs bleibt als entschieden sichtbar",
        )
        assertTrue("section: \"4.10\"" in read("candidates.yaml"), read("candidates.yaml"))
        assertEquals("a: b", RunFiles.yaml.readTree(read("verified.yaml"))[0]["reason"].asText())
        assertTrue(root.resolve("runs/b/text/s_KT/requirements.yaml").exists())
        assertFalse(root.resolve("runs/b/text/s_KON").exists())
        assertFalse(root.resolve("runs/b/proposal.md").exists() || root.resolve("runs/b/state.json").exists())
        assertEquals(before, from.resolve("candidates.yaml").readText())
    }

    private fun runs() =
        root
            .resolve("runs")
            .listDirectoryEntries()
            .map { it.name }
            .sorted()

    private fun rejects(
        text: String,
        source: String = "a",
        target: String = "b",
        sources: Set<String> = setOf("s_KT"),
    ) {
        val e = assertThrows<IllegalArgumentException> { Split.run(root, source, target, sources) }
        assertTrue(text in e.message!!, "'$text' fehlt in: ${e.message}")
        assertEquals(listOf("a"), runs())
    }

    @Test
    fun `ohne catalog yaml (spec, korrektur) wird der Auftrag übernommen und kein Katalog angelegt`() {
        assertFalse(from.resolve("catalog.yaml").exists())
        Split.run(root, "a", "b", setOf("s_KT"))
        assertTrue(root.resolve("runs/b/auftrag.yaml").exists())
        assertFalse(root.resolve("runs/b/catalog.yaml").exists())
    }

    @Test
    fun `unbekannte Quelle, vorhandenes Ziel und ungültige Namen ändern nichts`() {
        rejects("Quelle nicht im Lauf a: s_X", sources = setOf("s_X"))
        rejects("Lauf a gibt es schon", target = "a")
        rejects("Ungültige Quellen-ID", sources = setOf(".."))
        rejects("Ungültige Quellen-ID", sources = emptySet())
        rejects("Ungültige Lauf-ID", target = "../b")
        rejects("Lauf fehlt fehlt", source = "fehlt")
    }

    @Test
    fun `defekte oder falsch aufgebaute Datei nennt Datei und Feld und lässt keinen Rest`() {
        val broken =
            listOf(
                Triple("verified.yaml", "a: b: c\n", "verified.yaml: kein gültiges YAML"),
                Triple("verified.yaml", "urteile: []\n", "verified.yaml: Liste `verified`"),
                Triple("located.yaml", "", "located.yaml: Liste `results`"),
                Triple("sources.yaml", "- {id: s_KON}\n", "sources.yaml: Liste `sources`"),
                Triple("scope.yaml", "sources: [{url: x}]\n", "scope.yaml: Eintrag unter sources ohne id"),
                Triple("scope.yaml", "sources: [{id: s_KT}]\nnewSources: s_KT\n", "scope.yaml: Liste `newSources`"),
                Triple("coverage.yaml", "read: x\n", "coverage.yaml: Liste `read`"),
                Triple("fact-ids.yaml", "ids: []\nprefixes: [KT]\n", "fact-ids.yaml: `prefixes`"),
            )
        for ((name, content, message) in broken) {
            val original = from.resolve(name).readText()
            write(name, content)
            rejects(message)
            write(name, original)
        }
    }

    @Test
    fun `früher Lauf nur mit Kandidaten und optionale Schlüssel dürfen fehlen`() {
        write("scope.yaml", "sources: [{id: s_KT}]\n")
        write("coverage.yaml", "read: [{source: s_KT}]\n")
        assertEquals(1, Split.run(root, "a", "b", setOf("s_KT")))
        val early = root.resolve("runs/frueh").also { it.createDirectories() }
        early.resolve("candidates.yaml").writeText("- {id: K-1, source: s_KT}\n")
        assertEquals(1, Split.run(root, "frueh", "c", setOf("s_KT")))
        assertEquals(listOf("candidates.yaml"), root.resolve("runs/c").listDirectoryEntries().map { it.name })
    }

    @Test
    fun `vorhandenes excluded bleibt, ohne fremde Quelle kommt nichts dazu, Lückenprüfung wird übernommen`() {
        write(
            "selection.yaml",
            "selected:\n  - {url: \"https://x/s_KT/v/\", reason: x}\nexcluded:\n  - {url: \"https://x/vorher/\", reason: r}\n",
        )
        write("selection-review.yaml", "gaps: []\n")
        Split.run(root, "a", "b", setOf("s_KT"))
        val selection = RunFiles.yaml.readTree(read("selection.yaml"))
        assertEquals(listOf("https://x/s_KT/v/"), selection["selected"].map { it["url"].asText() })
        assertEquals(listOf("https://x/vorher/" to "r"), selection["excluded"].map { it["url"].asText() to it["reason"].asText() })
        assertEquals("gaps: []\n", read("selection-review.yaml"))
    }

    @Test
    fun `vorhandenes excluded bekommt die fremde Quelle angehängt, ungültiges selected bricht ab`() {
        write(
            "selection.yaml",
            "selected:\n  - {url: \"https://x/s_KT/v/\", reason: x}\n  - {url: \"https://x/s_KON/v/\", reason: y}\n" +
                "excluded:\n  - {url: \"https://x/vorher/\", reason: r}\n",
        )
        Split.run(root, "a", "b", setOf("s_KT"))
        assertEquals(
            listOf("https://x/vorher/", "https://x/s_KON/v/"),
            RunFiles.yaml.readTree(read("selection.yaml"))["excluded"].map { it["url"].asText() },
        )
        write("selection.yaml", "selected: x\n")
        val e = assertThrows<IllegalArgumentException> { Split.run(root, "a", "c", setOf("s_KT")) }
        assertTrue("selection.yaml: Liste `selected`" in e.message.orEmpty(), e.message)
    }

    @Test
    fun `Symlinks im Lauf werden nicht verfolgt`() {
        val secret = root.resolve("secret.txt").also { it.writeText("geheim") }
        for (name in listOf("text/s_KT/x.txt", "catalog.yaml", "candidates.yaml")) {
            val link = from.resolve(name)
            val original = if (link.exists()) link.readText() else null
            link.deleteIfExists()
            link.createSymbolicLinkPointingTo(secret)
            rejects("Symlink im Lauf nicht erlaubt: ${link.name}")
            link.deleteIfExists()
            original?.let { link.writeText(it) }
        }
        val dir = from.resolve("text/s_KT/sub")
        dir.createSymbolicLinkPointingTo(root)
        rejects("Symlink im Lauf nicht erlaubt: sub")
        assertEquals("geheim", secret.readText())
    }

    @Test
    fun `Befehl split nimmt mehrere Quellen`() {
        val out = ByteArrayOutputStream()
        val args = listOf("split", "--run", "a", "--to", "b", "--sources", "s_KT,s_KON", "--root", root.toString())
        assertEquals(0, run(args, PrintStream(out), PrintStream(ByteArrayOutputStream())))
        assertTrue("b: 2 Kandidaten" in out.toString())
    }
}
