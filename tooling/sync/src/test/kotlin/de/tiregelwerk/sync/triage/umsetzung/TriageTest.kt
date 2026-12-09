package de.tiregelwerk.sync.triage.umsetzung

import de.tiregelwerk.model.CatalogLoader
import de.tiregelwerk.sync.copyFixtureData
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunStateStore
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TriageTest {
    @TempDir
    lateinit var root: Path

    private val data get() = CatalogLoader.loadTree(root.resolve("data"))

    @BeforeEach
    fun setup() = copyFixtureData(root)

    private fun derive(auftrag: String) = Triage.derive(auftrag, data)

    private fun plain(
        mode: String?,
        hasText: Boolean,
    ) = TriageDerivation(mode, emptyList(), emptyList(), null, hasText)

    @Test
    fun `leerer Auftrag heißt spec ohne Text`() {
        assertEquals(plain("spec", hasText = false), derive("  "))
    }

    @Test
    fun `der Modus ist das erste Wort, der Rest ist Text`() {
        assertEquals(plain("neu", hasText = true), derive("neu Kartenterminal und Konnektor"))
        assertEquals(plain("spec", hasText = false), derive("spec"))
    }

    @Test
    fun `Satzzeichen trennen Wörter, Kennungen und Modus werden trotzdem erkannt`() {
        listOf("korrektur: F-BSP-001.", "korrektur (F-BSP-001)", "korrektur; F-BSP-001;", "korrektur \"F-BSP-001\"?").forEach {
            val base = derive(it)
            assertEquals("korrektur", base.mode, it)
            assertEquals(listOf("F-BSP-001"), base.ids, it)
        }
        assertEquals(plain("neu", hasText = true), derive("neu; Kartenterminal!"))
        assertEquals(plain("spec", hasText = false), derive("spec."))
    }

    @Test
    fun `fehlender oder falscher Modus wird zur Frage`() {
        listOf("Kartenterminal aufnehmen", "Spec x", "NEU x").forEach {
            val base = derive(it)
            assertNull(base.mode, it)
            assertContains(base.question!!, "Modus fehlt")
        }
    }

    @Test
    fun `bekannte Quelle im Auftrag wird zum sourceHint`() {
        val base = derive("spec gemSpec_Beispiel, bitte")
        assertEquals(listOf("gemSpec_Beispiel"), base.sourceHints)
        assertEquals(emptyList(), base.ids)
        assertNull(base.question)
    }

    @Test
    fun `neu für eine Quelle, die es schon gibt, fragt nach spec, für eine unbekannte nicht`() {
        val question = derive("neu gemSpec_Beispiel aufnehmen").question!!
        assertContains(question, "Die Quelle gemSpec_Beispiel ist schon in data/ (Version 1.0.0)")
        assertContains(question, "Meinst du spec?")
        assertNull(derive("neu gemSpec_Erfunden aufnehmen").question)
        assertContains(derive("neu gemSpec_Beispiel gemSpec_Erfunden").question!!, "Die Quelle gemSpec_Beispiel ist schon in data/")
        assertContains(derive("neu gemSpec_Beispiel F-BSP-999").question!!, "Die Quelle gemSpec_Beispiel ist schon in data/")
        assertNull(derive("spec gemSpec_Beispiel").question)
    }

    @Test
    fun `korrektur übernimmt Fakt, Eintrag und Quelle als ids und die Quelle des Fakts als sourceHint`() {
        val base = derive("korrektur F-BSP-002 stimmt nicht bei bsp-terminal und gemSpec_Beispiel")
        assertEquals(listOf("F-BSP-002", "bsp-terminal", "gemSpec_Beispiel"), base.ids)
        assertEquals(listOf("gemSpec_Beispiel"), base.sourceHints)
        assertNull(base.question)
    }

    @Test
    fun `korrektur mit nur einer Art von Kennung`() {
        assertEquals(TriageDerivation("korrektur", listOf("bsp-terminal"), emptyList(), null, true), derive("korrektur bsp-terminal"))
        assertEquals(
            TriageDerivation("korrektur", listOf("gemSpec_Beispiel"), listOf("gemSpec_Beispiel"), null, true),
            derive("korrektur gemSpec_Beispiel"),
        )
    }

    @Test
    fun `korrektur ohne bekannte Kennung wird zur Frage`() {
        listOf("korrektur stimmt nicht", "korrektur gemspec_beispiel", "korrektur").forEach {
            assertContains(derive(it).question!!, "korrektur nennt keine Kennung", message = it)
        }
    }

    @Test
    fun `Eintragsnamen zählen nur bei korrektur, in anderen Modi sind es Wörter`() {
        assertEquals(emptyList(), derive("spec bsp-terminal").ids)
        assertNull(derive("spec bsp-terminal").question)
        assertEquals(listOf("bsp-terminal"), derive("korrektur bsp-terminal").ids)
    }

    @Test
    fun `unbekannte Fakt-ID auch in kleiner Schreibweise und Fakt-ID bei anderem Modus werden zur Frage`() {
        assertContains(derive("korrektur F-BSP-999 stimmt nicht").question!!, "F-BSP-999 gibt es in data/facts nicht")
        assertContains(derive("korrektur f-bsp-001 stimmt nicht").question!!, "f-bsp-001 gibt es in data/facts nicht")
        assertContains(derive("neu Konnektor und F-BSP-001 berichtigen").question!!, "ein Lauf hat einen Modus")
    }

    @Test
    fun `lange Wörter stehen auf 80 Zeichen gekürzt in der Frage, kürzere unverändert`() {
        val question = derive("x".repeat(200)).question!!
        assertContains(question, "x".repeat(79) + "…")
        assertFalse("x".repeat(80) in question)
        assertContains(derive("y".repeat(80)).question!!, "y".repeat(80))
    }

    @Test
    fun `run schreibt triage yaml aus dem Auftrag und überschreibt nichts`() {
        RunStateStore(root).update("r1", "triage", "running", auftrag = "korrektur F-BSP-001 stimmt nicht")

        val base = Triage.run(root, "r1")

        val file = root.resolve("runs/r1/triage.yaml")
        val tree = RunFiles.yaml.readTree(file.toFile())
        assertEquals("korrektur", tree["mode"].asText())
        assertEquals(listOf("F-BSP-001"), tree["ids"].map { it.asText() })
        assertEquals(listOf("gemSpec_Beispiel"), tree["sourceHints"].map { it.asText() })
        assertEquals("", tree["area"].asText())
        assertEquals(0, tree["keywords"].size())
        assertEquals(listOf("F-BSP-001"), base.ids)
        val before = file.readText()
        val message = assertThrows<IllegalArgumentException> { Triage.run(root, "r1") }.message!!
        assertContains(message, "gibt es schon")
        assertContains(message, "neuen Lauf mit prepare starten")
        assertEquals(before, file.readText())
    }

    @Test
    fun `run ohne Laufstatus oder ohne data wirft eine Dateimeldung und legt nichts an`() {
        assertThrows<java.io.FileNotFoundException> { Triage.run(root, "r1") }
        RunStateStore(root).update("r1", "triage", "running", auftrag = "spec")
        root.resolve("data").toFile().deleteRecursively()
        assertThrows<NoSuchFileException> { Triage.run(root, "r1") }
        assertFalse(root.resolve("runs/r1/triage.yaml").exists())
    }

    @Test
    fun `state json ohne Schlüssel auftrag gilt als leerer Auftrag`() {
        val dir = root.resolve("runs/x").createDirectories()
        dir.resolve("state.json").writeText("{}")
        assertEquals("", Triage.auftrag(dir))
        assertTrue(derive(Triage.auftrag(dir)).mode == "spec")
    }
}
