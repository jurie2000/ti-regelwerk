package de.tiregelwerk.sync

import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path
import kotlin.io.path.createDirectories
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
        write("triage.yaml", "mode: neu\n")
        write("candidates.yaml", "- {id: K-1, source: s_KT, section: \"4.10\"}\n- {id: K-2, source: s_KON}\n")
        write("verified.yaml", "- {candidate: K-1, reason: \"a: b\"}\n- {candidate: K-2}\n")
        write("located.yaml", "results:\n  - {candidate: K-1}\n  - {candidate: K-2}\n")
        write("sources.yaml", "sources:\n  - {id: s_KT}\n  - {id: s_KON}\n")
        write("scope.yaml", "mode: neu\nsources:\n  - {id: s_KT}\n  - {id: s_KON}\nentries: []\nnewSources: [s_KT, s_KON]\n")
        write("selection.yaml", "selected:\n  - {url: \"https://x/s_KT/v/\"}\n  - {url: \"https://x/s_KON/v/\"}\n")
        write("coverage.yaml", "read:\n  - {source: s_KT}\n  - {source: s_KON}\nrejected:\n  - {id: A_1}\n  - {id: A_2}\n")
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
            "selection.yaml",
            "coverage.yaml",
            "fact-ids.yaml",
        ).forEach {
            val text = read(it)
            assertFalse("K-2" in text || "s_KON" in text || "A_2" in text, "$it: $text")
        }
        assertTrue("K-1" in read("fact-ids.yaml") && "s_KT: KT" in read("fact-ids.yaml"))
        assertTrue("A_1" in read("coverage.yaml"))
        assertTrue("section: \"4.10\"" in read("candidates.yaml"), read("candidates.yaml"))
        assertEquals("a: b", RunFiles.yaml.readTree(read("verified.yaml"))[0]["reason"].asText())
        assertTrue(root.resolve("runs/b/text/s_KT/requirements.yaml").exists())
        assertFalse(root.resolve("runs/b/text/s_KON").exists())
        assertFalse(root.resolve("runs/b/proposal.md").exists() || root.resolve("runs/b/state.json").exists())
        assertEquals(before, from.resolve("candidates.yaml").readText())
    }

    @Test
    fun `unbekannte Quelle, vorhandenes Ziel und ungültige Namen ändern nichts`() {
        assertThrows<IllegalArgumentException> { Split.run(root, "a", "b", setOf("s_X")) }
        assertThrows<IllegalArgumentException> { Split.run(root, "a", "a", setOf("s_KT")) }
        assertThrows<IllegalArgumentException> { Split.run(root, "a", "b", setOf("..")) }
        assertThrows<IllegalArgumentException> { Split.run(root, "a", "../b", setOf("s_KT")) }
        assertThrows<IllegalArgumentException> { Split.run(root, "fehlt", "b", setOf("s_KT")) }
        assertEquals(listOf("a"), root.resolve("runs").listDirectoryEntries().map { it.name })
    }

    @Test
    fun `Befehl split nimmt mehrere Quellen`() {
        val out = ByteArrayOutputStream()
        val args = listOf("split", "--run", "a", "--to", "b", "--sources", "s_KT,s_KON", "--root", root.toString())
        assertEquals(0, run(args, PrintStream(out), PrintStream(ByteArrayOutputStream())))
        assertTrue("b: 2 Kandidaten" in out.toString())
    }
}
