package de.tiregelwerk.sync.klaeren.umsetzung

import de.tiregelwerk.model.Catalog
import de.tiregelwerk.model.CatalogLoader
import de.tiregelwerk.model.Fact
import de.tiregelwerk.model.Status
import de.tiregelwerk.sync.copyFixtureData
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Vage Sätze gegen den kleinen Beispieldatenbestand: Beispielterminal und Beispielzugang mit Verbindung, Ablauf und Regel. */
class SearchTest {
    @TempDir
    lateinit var root: Path

    private lateinit var data: Catalog
    private val none = Evidence(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyMap())

    @BeforeEach
    fun setup() {
        copyFixtureData(root)
        data = CatalogLoader.loadTree(root.resolve("data"))
    }

    private fun search(
        text: String,
        catalog: Catalog = data,
        synonyms: List<Synonym> = emptyList(),
    ) = Search(catalog, synonyms).run(text)

    private fun Evidence.byHow(how: How) = hits.filter { it.how == how }.map { it.word to it.entry.id }

    private val terminal get() = data.components.first { it.id == "bsp-terminal" }
    private val both = "Beispielterminal und Beispielzugang"

    private fun fact(
        id: String,
        statement: String,
    ): Fact = data.facts.first().copy(id = id, statement = statement)

    @Test
    fun `beide Komponenten genannt ergibt die Verbindung mit beiden Enden`() {
        val e = search("Verbindung zwischen Beispielterminal und Beispielzugang stimmt nicht")

        assertEquals(
            setOf("bsp-terminal", "bsp-zugang"),
            e.hits
                .filter { it.entry.kind == Kind.COMPONENT }
                .map { it.entry.id }
                .toSet(),
        )
        assertEquals(listOf("bsp-terminal-zugang" to Ends.BOTH), e.links.map { it.connection.id to it.ends })
        assertEquals(emptyList(), e.unlinkedPairs)
        assertTrue(e.hits.all { it.how == How.EXACT })
        assertEquals(
            Status.BESTAETIGT,
            e.hits
                .first()
                .entry.status,
        )
    }

    @Test
    fun `nur eine Komponente nennt ihre Verbindungen mit einem Ende, Alias und Name treffen gleich`() {
        listOf("Beispielterminal", "das BT", "Beispiel-KT").forEach {
            val e = search("Ergänze Information zum $it")
            assertEquals(listOf("bsp-terminal"), e.hits.map { h -> h.entry.id }.distinct(), it)
            assertEquals(listOf("bsp-terminal-zugang" to Ends.ONE), e.links.map { l -> l.connection.id to l.ends }, it)
        }
    }

    @Test
    fun `zwei Komponenten ohne Verbindung stehen als Paar ohne Verbindung`() {
        val e = search(both, data.copy(connections = emptyList()))
        assertEquals(listOf(listOf("bsp-terminal", "bsp-zugang")), e.unlinkedPairs.map { it.sorted() })
        assertEquals(emptyList(), e.links)
    }

    @Test
    fun `ein Ablauf trifft über seinen Namen und über die Komponenten seiner Schritte, nicht über eine allein`() {
        assertEquals(listOf("bsp-karte-lesen"), search(both).flows.map { it.id })
        val byName = search("Karte lesen")
        assertEquals(listOf("bsp-karte-lesen" to Kind.FLOW), byName.hits.map { it.entry.id to it.entry.kind })
        assertEquals(listOf("bsp-karte-lesen"), byName.flows.map { it.id })
        assertEquals(emptyList(), search("Beispielterminal").flows)
    }

    @Test
    fun `eine Regel trifft nur, wenn alle ihre Gegenstände genannt sind, und nicht ohne Gegenstände`() {
        assertEquals(listOf("bsp-ein-zugang-je-terminal"), search(both).rules.map { it.id })
        assertEquals(emptyList(), search("Beispielterminal").rules)
        val rule = data.rules.first().copy(subjects = emptyList())
        assertEquals(emptyList(), search(both, data.copy(rules = listOf(rule))).rules)
    }

    @Test
    fun `Listen sind ab sechs Einträgen auf fünf gekürzt und truncated nennt die volle Länge, bei fünf nicht`() {
        fun rules(n: Int) = data.copy(rules = List(n) { data.rules.first().copy(id = "r$it") })

        fun links(n: Int) = data.copy(connections = List(n) { data.connections.first().copy(id = "c$it") })

        fun flows(n: Int) = data.copy(flows = List(n) { data.flows.first().copy(id = "f$it") })
        listOf<Triple<String, (Int) -> Catalog, (Evidence) -> Int>>(
            Triple("rules", ::rules) { it.rules.size },
            Triple("links", ::links) { it.links.size },
            Triple("flows", ::flows) { it.flows.size },
        ).forEach { (name, build, size) ->
            assertEquals(emptyMap(), search(both, build(5)).truncated, name)
            val six = search(both, build(6))
            assertEquals(5, size(six), name)
            assertEquals(mapOf(name to 6), six.truncated, name)
        }
    }

    @Test
    fun `Fakten sind auf fünf gekürzt, auch hier nennt truncated die volle Länge`() {
        fun facts(n: Int) = data.copy(facts = List(n) { fact("F-T-00$it", "Quantenverschraenkung ist neu") })
        assertEquals(emptyMap(), search("Quantenverschraenkung", facts(5)).truncated)
        val six = search("Quantenverschraenkung", facts(6))
        assertEquals(5, six.facts.size)
        assertEquals(mapOf("facts" to 6), six.truncated)
    }

    @Test
    fun `Treffer, Paare und unbekannte Wörter sind gekürzt`() {
        val template = terminal
        val many = List(12) { template.copy(id = "k$it", name = "Kompo${'a' + it}x", aliases = emptyList()) }
        val names = many.joinToString(" ") { it.name }
        val e = search(names, data.copy(components = many, connections = emptyList(), flows = emptyList(), rules = emptyList()))
        assertEquals(10, e.hits.size)
        assertEquals(5, e.unlinkedPairs.size)
        assertEquals(mapOf("hits" to 12, "unlinkedPairs" to 66), e.truncated)
        val unknown = search((1..12).joinToString(" ") { "wort${'a' + it}x" })
        assertEquals(10, unknown.unrecognized.size)
        assertEquals(mapOf("unrecognized" to 12), unknown.truncated)
    }

    @Test
    fun `Treffer stehen nach Sicherheit geordnet`() {
        val e = search("bsp-zugang Beispielterminal Beispielzugangg", synonyms = listOf(Synonym("Lesegerät", "Beispielterminal")))
        assertEquals(listOf(How.ID, How.EXACT, How.SIMILAR), e.hits.map { it.how })
    }

    @Test
    fun `Tippfehler werden als similar markiert und kurze Wörter nie`() {
        assertEquals(listOf("beispielterminl" to "bsp-terminal"), search("Beispielterminl stimmt nicht").byHow(How.SIMILAR))
        assertEquals(emptyList(), search("bq bs").hits)
        assertEquals(emptyList(), search("Beispielzugangsss").hits)
        assertEquals(emptyList(), search("beisp").hits)
    }

    @Test
    fun `Synonyme führen zum Begriff, auch mehrteilige, aber nur wenn der Begriff einen Eintrag hat`() {
        val synonyms =
            listOf(Synonym("Lesegerät", "Beispielterminal"), Synonym("Karten Leser", "Beispielterminal"), Synonym("Phantom", "Gibtesnicht"))
        assertEquals(
            listOf("lesegeraet" to "bsp-terminal"),
            search("Ist das Lesegerät aufgenommen", synonyms = synonyms).byHow(How.SYNONYM),
        )
        assertEquals(
            listOf("karten leser" to "bsp-terminal"),
            search("Ist der Karten-Leser aufgenommen", synonyms = synonyms).byHow(How.SYNONYM),
        )
        assertEquals(emptyList(), search("Phantom", synonyms = synonyms).hits)
        val both = search("Beispielterminal und Lesegerät", synonyms = synonyms)
        assertEquals(setOf(How.EXACT, How.SYNONYM), both.hits.map { it.how }.toSet())
    }

    @Test
    fun `ein exakter Treffer unterdrückt Tippfehler und Namensteile desselben Eintrags`() {
        val e = search("Beispielterminal Beispielterminl Beispiel")
        assertEquals(setOf(How.EXACT), e.hits.map { it.how }.toSet())
    }

    @Test
    fun `Namensteile treffen ab sechs Zeichen, davor und bei Stoppwörtern nicht`() {
        val alias = terminal.copy(aliases = listOf("Fuenf-Sechs1"))
        val catalog = data.copy(components = listOf(alias))
        assertEquals(emptyList(), search("fuenf", catalog).hits)
        assertEquals(listOf("sechs1" to "bsp-terminal"), search("sechs1", catalog).byHow(How.PART))
        assertTrue(search("Beispiel").byHow(How.PART).isNotEmpty())
    }

    @Test
    fun `eine Quelle trifft über ihre Kennung und über ihren Titel`() {
        val byTitle = search("Beispiel Spezifikation").hits.filter { it.entry.kind == Kind.SOURCE }
        assertEquals(listOf(How.EXACT), byTitle.map { it.how })
        assertEquals("gemSpec_Beispiel", byTitle.single().entry.id)
        assertEquals(
            listOf("gemSpec_Beispiel"),
            search("gemSpec Beispiel").hits.filter { it.entry.kind == Kind.SOURCE }.map { it.entry.id },
        )
    }

    @Test
    fun `der Status kommt aus dem Eintrag`() {
        val plausible = terminal.copy(status = Status.PLAUSIBEL)
        val e = search("Beispielterminal", data.copy(components = listOf(plausible)))
        assertEquals(
            Status.PLAUSIBEL,
            e.hits
                .single()
                .entry.status,
        )
    }

    @Test
    fun `ein unbekannter Name trifft nichts und steht unter unrecognized`() {
        val e = search("Ergänze Information zum Erfundenen Gerät")
        assertEquals(emptyList(), e.hits)
        assertEquals(listOf("erfundenen", "geraet"), e.unrecognized)
    }

    @Test
    fun `Kennungen zählen nicht als Namen und nennen ihren Fakt, auch mit Satzzeichen und mehrfach`() {
        val e = search("Ist F-BSP-001, bitte prüfen. Und F-BSP-002!")
        assertEquals(emptyList(), e.hits)
        assertEquals(listOf("F-BSP-001", "F-BSP-002"), e.facts.filter { it.named }.map { it.id })
        assertEquals(emptyList(), e.unrecognized)
    }

    @Test
    fun `unbekannte oder kleingeschriebene Kennungen sind keine Kennungen`() {
        listOf("F-BSP-999", "f-bsp-001").forEach {
            val e = search("korrektur $it")
            assertEquals(emptyList(), e.facts.filter { f -> f.named }, it)
            assertEquals(emptyList(), e.hits.filter { h -> h.how == How.ID }, it)
        }
    }

    @Test
    fun `sich überlappende Kennungen bleiben ganz`() {
        val e = search("Ist bsp-terminal bsp-terminal-zugang schon da")
        assertEquals(listOf("bsp-terminal", "bsp-terminal-zugang"), e.hits.map { it.entry.id })
        assertEquals(setOf(How.ID), e.hits.map { it.how }.toSet())
        assertEquals(emptyList(), e.unrecognized)
        assertEquals(1, search("bsp-terminal bsp-terminal bsp-terminal.").hits.size)
    }

    @Test
    fun `eine Eintragskennung trifft ihren Eintrag mit how id, auch eine Quellenkennung`() {
        val e = search("korrektur bsp-terminal-zugang gemSpec_Beispiel")
        assertEquals(
            listOf("bsp-terminal-zugang" to Kind.CONNECTION, "gemSpec_Beispiel" to Kind.SOURCE),
            e.hits.map {
                it.entry.id to
                    it.entry.kind
            },
        )
        assertTrue(e.hits.all { it.how == How.ID })
        assertEquals(emptyList(), e.links)
    }

    @Test
    fun `doppelte Treffer erscheinen einmal, Name und Alias getrennt`() {
        assertEquals(listOf("beispielterminal", "bt"), search("Beispielterminal Beispielterminal BT").hits.map { it.word })
        assertEquals(2, search("Beispielterminal bsp-terminal").hits.size)
    }

    @Test
    fun `ein genannter Fakt steht nur einmal in facts, auch wenn seine Wörter ihn ebenfalls treffen`() {
        val e = search("F-BSP-001 Beispielterminal gepairt")
        assertEquals(1, e.facts.count { it.id == "F-BSP-001" })
        assertTrue(e.facts.first().named)
    }

    @Test
    fun `Fakten treffen mit zwei Inhaltswörtern, bei einem einzigen reicht eines`() {
        assertEquals("F-BSP-002", search("Terminal und Zugang kommunizieren per SICCT").facts.first().id)
        assertEquals(emptyList(), search("Zugang Quatsch").facts)
        assertTrue(search("SICCT").facts.any { it.id == "F-BSP-002" })
    }

    @Test
    fun `Fakten stehen nach Treffern, dann nach Kennung geordnet, genannte Fakten zuerst und ohne Kürzung`() {
        val facts = listOf(fact("F-T-001", "alpha beta"), fact("F-T-002", "alpha beta gamma"), fact("F-T-003", "alpha beta gamma"))
        assertEquals(listOf("F-T-002", "F-T-003", "F-T-001"), search("alpha beta gamma", data.copy(facts = facts)).facts.map { it.id })
        val many = List(7) { fact("F-T-1$it", "alpha beta") } + fact("F-T-000", "irgendwas")
        val named = search("F-T-000 alpha beta", data.copy(facts = many))
        assertEquals(6, named.facts.size)
        assertEquals("F-T-000", named.facts.first().id)
    }

    @Test
    fun `Mehrzahl und Beugung treffen, zu kurze Wortanfänge nicht, Aussagen sind auf 300 Zeichen gekürzt`() {
        val facts = listOf(fact("F-T-001", "terminal zugang ${"x".repeat(400)}"))
        assertEquals(listOf("F-T-001"), search("Terminals Zugangs", data.copy(facts = facts)).facts.map { it.id })
        assertEquals(emptyList(), search("term", data.copy(facts = facts)).facts)
        assertEquals(
            300,
            search("Terminals Zugangs", data.copy(facts = facts))
                .facts
                .single()
                .statement.length,
        )
    }

    @Test
    fun `Satzzeichen, Sonderzeichen und Trennstriche`() {
        assertEquals(
            setOf("bsp-terminal", "bsp-zugang"),
            search("Ist (Beispielterminal), Beispielzugang!?").hits.map { it.entry.id }.toSet(),
        )
        val hyphen = search("Beispiel-Terminal")
        assertTrue(hyphen.hits.isNotEmpty() && hyphen.hits.all { it.how == How.PART })
        assertEquals(listOf("groesse", "uebertragung"), search("Größe Übertragung").unrecognized)
        assertEquals(none, search("日本語 😀"))
    }

    @Test
    fun `leere Sätze, nur Satzzeichen und nur Funktionswörter ergeben nichts`() {
        listOf("", "   ", "!!!", "und der", "neu spec korrektur").forEach { assertEquals(none, search(it), "'$it'") }
    }

    @Test
    fun `sehr lange Sätze laufen durch und liefern keine Dubletten`() {
        assertTimeoutPreemptively(Duration.ofSeconds(30)) {
            val e = search("Beispielterminal ".repeat(10_000))
            assertEquals(1, e.hits.size)
            val oneWord = search("a".repeat(5_000))
            assertEquals(1, oneWord.unrecognized.size)
            assertFalse(search("Wort ".repeat(10_000)).hits.isNotEmpty())
        }
    }
}
