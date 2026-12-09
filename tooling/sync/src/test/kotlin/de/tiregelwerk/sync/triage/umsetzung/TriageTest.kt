package de.tiregelwerk.sync.triage.umsetzung

import de.tiregelwerk.model.CatalogLoader
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunStateStore
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TriageTest {
    @TempDir
    lateinit var root: Path

    private val data get() = CatalogLoader.loadTree(root.resolve("data"))

    @BeforeEach
    fun setup() {
        Path
            .of(
                "../model/src/test/resources/fixtures/data",
            ).toAbsolutePath()
            .normalize()
            .toFile()
            .copyRecursively(root.resolve("data").toFile())
    }

    private fun derive(auftrag: String) = Triage.derive(auftrag, data)

    @Test
    fun `leerer Auftrag heißt spec ohne Text`() {
        val base = derive("  ")
        assertEquals(TriageBase("spec", emptyList(), emptyList(), null, hasText = false), base)
    }

    @Test
    fun `der Modus ist das erste Wort, der Rest ist Text`() {
        assertEquals(TriageBase("neu", emptyList(), emptyList(), null, hasText = true), derive("neu Kartenterminal und Konnektor"))
        assertEquals(TriageBase("spec", emptyList(), emptyList(), null, hasText = false), derive("spec"))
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
    fun `korrektur übernimmt Fakt, Eintrag und Quelle als ids und die Quelle des Fakts als sourceHint`() {
        val base = derive("korrektur F-BSP-002 stimmt nicht bei bsp-terminal und gemSpec_Beispiel")
        assertEquals(listOf("F-BSP-002", "bsp-terminal", "gemSpec_Beispiel"), base.ids)
        assertEquals(listOf("gemSpec_Beispiel"), base.sourceHints)
        assertNull(base.question)
    }

    @Test
    fun `Eintragsnamen zählen nur bei korrektur, in anderen Modi sind es Wörter`() {
        val base = derive("spec bsp-terminal")
        assertEquals(emptyList(), base.ids)
        assertNull(base.question)
    }

    @Test
    fun `unbekannte Fakt-ID und Fakt-ID bei anderem Modus werden zur Frage`() {
        assertContains(derive("korrektur F-BSP-999 stimmt nicht").question!!, "F-BSP-999 gibt es in data/facts nicht")
        assertContains(derive("neu Konnektor und F-BSP-001 berichtigen").question!!, "Ein Lauf hat einen Modus")
    }

    @Test
    fun `lange Wörter stehen gekürzt in der Frage`() {
        assertTrue(derive("x".repeat(200)).question!!.length < 200)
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
        assertEquals(base.ids, listOf("F-BSP-001"))
        val before = file.readText()
        assertContains(assertThrows<IllegalArgumentException> { Triage.run(root, "r1") }.message!!, "gibt es schon")
        assertEquals(before, file.readText())
    }

    @Test
    fun `run ohne Laufstatus wirft eine Dateimeldung und legt nichts an`() {
        assertThrows<java.io.FileNotFoundException> { Triage.run(root, "r1") }
        assertTrue(!root.resolve("runs/r1/triage.yaml").exists())
    }
}
