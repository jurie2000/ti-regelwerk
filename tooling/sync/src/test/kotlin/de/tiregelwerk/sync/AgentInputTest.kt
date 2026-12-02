package de.tiregelwerk.sync

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class AgentInputTest {
    @TempDir
    lateinit var root: Path

    private fun file(
        name: String,
        content: String,
    ) = root.resolve("runs/r1/$name").also { it.parent.createDirectories() }.writeText(content.trimIndent())

    private fun read(name: String) = root.resolve("runs/r1/$name").readText()

    @Test
    fun `verify-input enthält Kandidat und Fundstelle, aber nie note, confidence oder warnings`() {
        file(
            "candidates.yaml",
            """
            - {id: K-001, source: s, section: "1", quote: q1, statement: a1, note: GEHEIM, confidence: hoch}
            - {id: K-002, source: s, section: "2", quote: q2, statement: a2}
            """,
        )
        file(
            "located.yaml",
            """
            results:
              - {candidate: K-001, status: gefunden, locator: {section: "1", keyword: MUSS}, confidence: hoch, warnings: [x]}
              - {candidate: K-002, status: nicht_auffindbar, reason: Zitat fehlt, confidence: mittel}
            """,
        )

        val prompt = AgentInput.run(root, "r1", "gegenpruefer")

        assertContains(prompt, "Worktree: ${root.toAbsolutePath()}")
        assertContains(prompt, "Eingabe: ${root.resolve("runs/r1/verify-input.yaml")}")
        val input = read("verify-input.yaml")
        listOf("id: K-001", "statement: a1", "keyword: MUSS", "status: nicht_auffindbar", "reason: Zitat fehlt").forEach {
            assertContains(input, it)
        }
        listOf("note", "GEHEIM", "confidence", "warnings").forEach { assertFalse(it in input, it) }
    }

    @Test
    fun `fehlende Fundstelle ist ein Fehler`() {
        file("candidates.yaml", """- {id: K-001, source: s, section: "1", quote: q}""")
        file("located.yaml", "results: []")
        assertThrows<IllegalArgumentException> { AgentInput.run(root, "r1", "gegenpruefer") }
    }

    @Test
    fun `extractor bekommt die zu den Stichworten passenden Abschnitte ohne Quelltexte im Auftrag`() {
        file("triage.yaml", "{mode: neu, keywords: [Pairing]}")
        file(
            "text/s/toc.yaml",
            """
            sections:
              - {number: "1", title: Einleitung, chars: 1, file: 1.txt}
              - {number: "2", title: Pairing TITEL, chars: 1, file: 2.txt}
              - {number: "3", title: Betrieb, chars: 1, file: 3.txt}
            """,
        )
        file("text/s/requirements.yaml", """requirements: [{id: A_1, section: "3", title: pairing prüfen}]""")

        val prompt = AgentInput.run(root, "r1", "extractor")

        assertEquals(
            listOf("2.txt", "3.txt"),
            prompt.lines().filter { it.startsWith("- ") }.map { Path.of(it.removePrefix("- ")).fileName.toString() },
        )
        assertFalse("TITEL" in prompt)
        assertContains(read("extract-input.yaml"), "Pairing TITEL")
    }

    @Test
    fun `bearbeiter bekommt den Modus, unbekannte Agents und Läufe sind Fehler`() {
        file("triage.yaml", "{mode: spec}")
        assertContains(AgentInput.run(root, "r1", "bearbeiter"), "Modus: spec")
        assertThrows<IllegalArgumentException> { AgentInput.run(root, "r1", "nix") }
        assertThrows<IllegalArgumentException> { AgentInput.run(root, "r2", "pruefer") }
    }
}
