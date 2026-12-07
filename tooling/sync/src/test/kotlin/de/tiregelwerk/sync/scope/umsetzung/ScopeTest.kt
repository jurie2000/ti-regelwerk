package de.tiregelwerk.sync.scope.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.triage.pruefung.triage
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScopeTest {
    @TempDir
    lateinit var root: Path

    private val fixtures = Path.of("../model/src/test/resources/fixtures/data").toAbsolutePath().normalize()
    private val dir get() = root.resolve("runs/r1")
    private val base = "https://gemspec.gematik.de/docs/gemSpec"

    @BeforeEach
    fun setup() {
        fixtures.toFile().copyRecursively(root.resolve("data").toFile())
        root.resolve("data/sources/gemSpec_Zweit.yaml").writeText(
            """
            id: gemSpec_Zweit
            factPrefix: ZW
            title: Zweite Spezifikation
            url: $base/gemSpec_Zweit/gemSpec_Zweit_V2.0.0/
            version: "2.0.0"
            retrieved: 2026-11-28
            sha256: "1111111111111111111111111111111111111111111111111111111111111111"
            revision: 1
            lastChange: { type: neu, date: 2026-11-28 }
            """.trimIndent() + "\n",
        )
        root.resolve("data/facts/gemSpec_Zweit.yaml").writeText(
            """
            - id: F-ZW-001
              source: gemSpec_Zweit
              section: "1.1"
              statement: Der Fachdienst speichert Verordnungen verschlüsselt.
              revision: 1
              lastChange: { type: neu, date: 2026-11-28 }
            """.trimIndent() + "\n",
        )
        root.resolve("data/model/components/zweit-dienst.yaml").writeText(
            """
            id: zweit-dienst
            name: Fachdienst
            kind: service
            summary: Speichert Verordnungen.
            aliases: [FD]
            basedOn: [F-ZW-001]
            status: bestätigt
            validFrom: 2026-01-01
            revision: 1
            lastChange: { type: neu, date: 2026-11-28 }
            """.trimIndent() + "\n",
        )
        dir.createDirectories()
    }

    private fun triage(yaml: String) = dir.resolve("triage.yaml").writeText(yaml)

    @Test
    fun `Stichwort trifft Quelle über id, Titel oder Fakt, abhängige Einträge über basedOn`() {
        triage("mode: spec\nkeywords: [Beispiel-Spezifikation]\n")
        val byTitle = Scope.run(root, "r1")
        assertEquals(listOf("gemSpec_Beispiel"), byTitle.sources.map { it.id })
        assertEquals(
            listOf("bsp-ein-zugang-je-terminal", "bsp-karte-lesen", "bsp-terminal", "bsp-terminal-zugang", "bsp-zugang"),
            byTitle.entries,
        )
        triage("mode: spec\nsourceHints: [GEMSPEC_ZWEIT]\n")
        assertEquals(listOf("gemSpec_Zweit"), Scope.run(root, "r1").sources.map { it.id })
        triage("mode: korrektur\nkeywords: [verschlüsselt]\n")
        val byFact = Scope.run(root, "r1")
        assertEquals(listOf("gemSpec_Zweit"), byFact.sources.map { it.id })
        assertEquals(listOf("zweit-dienst"), byFact.entries)
    }

    @Test
    fun `scope yaml liefert Quellen mit Altwerten für sources-check`() {
        triage("mode: spec\nkeywords: [Zweite]\n")
        Scope.run(root, "r1")
        val out = dir.resolve("scope.yaml").readText()
        assertTrue(out.contains("mode: spec") && out.contains("id: gemSpec_Zweit") && out.contains("version: 2.0.0"))
        val node = RunFiles.yaml.readTree(dir.resolve("scope.yaml").toFile())
        assertEquals("gemSpec_Zweit", node["sources"][0]["id"].asText())
        assertEquals("zweit-dienst", node["entries"][0].asText())
    }

    @Test
    fun `spec ohne Stichworte nimmt alle Quellen, korrektur ohne Treffer keine`() {
        triage("mode: spec\nkeywords: []\n")
        assertEquals(
            setOf("gemSpec_Beispiel", "gemSpec_Zweit"),
            Scope
                .run(root, "r1")
                .sources
                .map { it.id }
                .toSet(),
        )
        triage("mode: korrektur\nkeywords: [gibtsnicht]\n")
        val none = Scope.run(root, "r1")
        assertTrue(none.sources.isEmpty() && none.entries.isEmpty())
    }

    @Test
    fun `ids nehmen Quelle, Fakt oder Eintrag samt Quelle auf`() {
        triage("mode: korrektur\nids: [F-ZW-001]\n")
        assertEquals(listOf("gemSpec_Zweit"), Scope.run(root, "r1").sources.map { it.id })
        triage("mode: korrektur\nids: [bsp-terminal]\n")
        val r = Scope.run(root, "r1")
        assertEquals(listOf("gemSpec_Beispiel"), r.sources.map { it.id })
        assertTrue("bsp-terminal" in r.entries)
    }

    @Test
    fun `ungültiger Modus und Lauf-ID werden abgelehnt`() {
        triage("mode: egal\n")
        assertThrows<IllegalArgumentException> { Scope.run(root, "r1") }
        assertThrows<IllegalArgumentException> { Scope.run(root, "../r1") }
    }

    private fun neu(
        selected: String,
        auftrag: String? = null,
    ) {
        triage("mode: neu\nkeywords: [Kartenterminal]\n")
        dir.resolve("catalog.yaml").writeText(
            "entries:\n  - {title: gemSpec_KT, url: \"$base/gemSpec_KT/gemSpec_KT_V3.17.1/\", docType: gemSpec, " +
                "version: 3.17.1, foundOn: x}\n" +
                "  - {title: gemSpec_Kon, url: \"$base/gemSpec_Kon/\", docType: gemSpec, foundOn: x}\n",
        )
        dir.resolve("selection.yaml").writeText("selected:\n$selected")
        dir.resolve("selection-review.yaml").writeText("gaps: []\n")
        if (auftrag != null) dir.resolve("state.json").writeText("""{"runId":"r1","auftrag":"$auftrag"}""")
    }

    @Test
    fun `Modus neu übernimmt gewählte Katalog-URLs als neue Quellen ohne Altwerte`() {
        neu("  - {url: \"$base/gemSpec_KT/gemSpec_KT_V3.17.1/\", reason: passt}\n  - {url: \"$base/gemSpec_Kon/\", reason: passt}\n")
        val r = Scope.run(root, "r1")
        assertEquals(listOf("gemSpec_KT", "gemSpec_Kon"), r.newSources)
        val kt = r.sources.first { it.id == "gemSpec_KT" }
        assertEquals("$base/gemSpec_KT/gemSpec_KT_V3.17.1/", kt.url)
        assertEquals(null, kt.version)
        assertFalse(dir.resolve("scope.yaml").readText().contains("sha256: null"))
    }

    @Test
    fun `Modus neu lehnt URLs ausserhalb des Katalogs und ausserhalb der Allowlist ab`() {
        neu("  - {url: \"$base/gemSpec_Anderes/\", reason: passt}\n")
        assertThrows<IllegalArgumentException> { Scope.run(root, "r1") }
        neu(
            "  - {url: \"https://evil.example/docs/gemSpec/gemSpec_KT/\", reason: passt}\n",
            auftrag = "bitte https://evil.example/docs/gemSpec/gemSpec_KT/ aufnehmen",
        )
        assertThrows<IllegalArgumentException> { Scope.run(root, "r1") }
        assertFalse(dir.resolve("scope.yaml").toFile().exists())
    }

    @Test
    fun `URL ausserhalb des Katalogs ist erlaubt, wenn sie wörtlich im Auftrag steht und auf der Allowlist liegt`() {
        val url = "$base/gemSpec_Anderes/"
        neu("  - {url: \"$url\", reason: passt}\n", auftrag = "Bitte $url aufnehmen")
        assertEquals(listOf("gemSpec_Anderes"), Scope.run(root, "r1").newSources)
    }

    @Test
    fun `bereits bekannte Quelle wird bei neu nicht doppelt geführt, andere Modi ignorieren selection`() {
        triage("mode: neu\nkeywords: [Zweite]\n")
        dir
            .resolve(
                "catalog.yaml",
            ).writeText("entries:\n  - {title: gemSpec_Zweit, url: \"$base/gemSpec_Zweit/\", docType: gemSpec, foundOn: x}\n")
        dir.resolve("selection.yaml").writeText("selected:\n  - {url: \"$base/gemSpec_Zweit/\", reason: passt}\n")
        dir.resolve("selection-review.yaml").writeText("gaps: []\n")
        val r = Scope.run(root, "r1")
        assertEquals(listOf("gemSpec_Zweit"), r.sources.map { it.id })
        assertTrue(r.newSources.isEmpty())
        neu("  - {url: \"$base/gemSpec_Anderes/\", reason: passt}\n")
        triage("mode: spec\nkeywords: [Zweite]\n")
        assertTrue(Scope.run(root, "r1").newSources.isEmpty())
    }
}
