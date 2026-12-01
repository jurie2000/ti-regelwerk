package de.tiregelwerk.mcp

import de.tiregelwerk.build.SqliteBuilder
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.time.LocalDate
import kotlin.io.path.copyTo
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.walk
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Zählt die Archiv-Zugriffe: das Archiv darf nur bei altem Stichtag geöffnet werden. */
private class Counting(
    val inner: Source,
) : Source by inner {
    var archiveCalls = 0

    override fun archive() = inner.archive().also { archiveCalls++ }
}

class ToolsTest {
    private val fixtures = Path.of("../model/src/test/resources/fixtures").toAbsolutePath().normalize()
    private val schemaDir = Path.of("../../schema").toAbsolutePath().normalize()
    private val today = LocalDate.parse("2026-11-28")
    private val footer = "Daten v2026.12.0 · Stand 2026-12-01"

    /** Baut die Fixture-Datenbanken (`<site>/v/2026.12.0/`) samt `changes.json` zweier Versionen; Archiv mit einem früheren Stand. */
    private fun site(prepare: (Path) -> Unit = {}): Path {
        val root = Files.createTempDirectory("repo")
        listOf(fixtures to root, schemaDir to root.resolve("schema")).forEach { (from, to) ->
            from.walk().filter { Files.isRegularFile(it) }.forEach {
                val target = to.resolve(it.relativeTo(from).toString())
                Files.createDirectories(target.parent)
                it.copyTo(target)
            }
        }
        prepare(root)
        val dir = SqliteBuilder.build(root, root.resolve("site"))
        DriverManager.getConnection("jdbc:sqlite:${dir.resolve("ti-archive.sqlite")}").use {
            it.createStatement().execute(
                "INSERT INTO states (entity_id, valid_from, valid_until, status, summary) VALUES ('bsp-terminal', '2010-01-01', '2016-12-31', 'bestätigt', 'Uraltstand im Archiv.')",
            )
        }
        dir.resolve("changes.json").writeText(
            """{"version":"2026.12.0","changes":[{"id":"bsp-terminal","kind":"component","change":"neu","revision":1},{"id":"bsp-altgeraet","kind":"component","change":"archiviert","revision":3}]}""",
        )
        val next = Files.createDirectories(dir.parent.resolve("2027.01.0"))
        next.resolve("changes.json").writeText(
            """{"version":"2027.01.0","previous":"2026.12.0","changes":[{"id":"bsp-terminal","kind":"component","change":"spec","revision":2,"note":"Ab 2027 nur ein Zugang."},{"id":"F-BSP-001","kind":"fact","change":"korrektur","revision":2,"note":"Tippfehler."}]}""",
        )
        return dir
    }

    private fun tools(
        today: LocalDate = this.today,
        dir: Path = site(),
    ) = Counting(localSource(dir.resolve("ti.sqlite"))).let { it to Tools(it, today) }

    @Test
    fun `get today uses previous state and matches the documented format`() {
        val (src, t) = tools()
        val out = t.get("bsp-terminal")
        assertEquals(
            """
            bsp-terminal · Beispielterminal · device · bestätigt · gilt seit 2017-01-01
            Liest Karten, gepairt mit mehreren Zugängen.
            Verbindungen: bsp-zugang (bsp-terminal-zugang, SICCT)
            Belege: F-BSP-001
            $footer
            """.trimIndent(),
            out,
        )
        assertEquals(0, src.archiveCalls)
    }

    @Test
    fun `get after validFrom shows current state and omits empty fields`() {
        val out = tools(LocalDate.parse("2027-02-01")).second.get("bsp-terminal")
        assertContains(out, "gilt seit 2027-01-01")
        assertContains(out, "genau einem Zugang")
        assertFalse(out.contains("Stichtag"))
        assertFalse(out.contains("null"))
    }

    @Test
    fun `explicit at selects previous state and prints the date`() {
        val (src, t) = tools(LocalDate.parse("2027-02-01"))
        val out = t.get("bsp-terminal", at = "2020-06-01")
        assertContains(out, "mehreren Zugängen")
        assertContains(out, "Stichtag 2020-06-01")
        assertTrue(out.endsWith(footer))
        assertTrue(src.archiveCalls > 0, "alter Stichtag: Archiv wird zusätzlich geladen")
    }

    @Test
    fun `archive is opened only for old at and only when needed`() {
        val (src, t) = tools()
        assertContains(t.get("bsp-altgeraet"), "Nicht gefunden")
        assertContains(t.search("Altgerät"), "Keine Treffer")
        assertContains(t.get("bsp-terminal", at = "2027-06-01"), "gilt seit 2027-01-01")
        assertEquals(0, src.archiveCalls)

        assertContains(t.get("bsp-altgeraet", at = "2020-01-01"), "bsp-altgeraet · Altgerät · device · entfallen · gilt seit 2010-01-01")
        assertTrue(src.archiveCalls > 0)
        assertContains(t.get("bsp-terminal", at = "2012-05-05"), "Uraltstand im Archiv.")
        assertContains(t.search("Altgerät", at = "2020-01-01"), "bsp-altgeraet")
        assertContains(t.get("bsp-altgeraet", at = "2000-01-01"), "gilt am 2000-01-01 nicht")
        assertContains(t.get("bsp-altgeraet", at = "2025-06-01"), "Nicht gefunden") // nach der Archivgrenze: Archiv bleibt zu
    }

    @Test
    fun `get include facts sources history`() {
        val out = tools().second.get("bsp-terminal", include = listOf("facts", "sources", "history", "description"))
        assertContains(out, "F-BSP-001: Ein Beispielterminal ist gleichzeitig nur mit einem Zugang gepairt. (gemSpec_Beispiel 4.2.1)")
        assertContains(out, "Quelle gemSpec_Beispiel: Beispiel-Spezifikation v1.0.0")
        assertContains(out, "Revision 2, spec 2026-12-03: Ab 2027")
        assertContains(out, "Früherer Stand 2017-01-01 bis 2026-12-31")
        assertContains(out, "Ausführliche Beschreibung")
    }

    @Test
    fun `get include facts zeigt die Fundstelle mit Link, ohne locator keine Zeile`() {
        val old = "  statement: Ein Beispielterminal ist gleichzeitig nur mit einem Zugang gepairt.\n"
        val link = "https://gemspec.gematik.de/docs/gemSpec/gemSpec_Beispiel/gemSpec_Beispiel_V1.0.0/#A_90001"
        val with =
            tools(
                dir =
                    site { root ->
                        val f = root.resolve("data/facts/gemSpec_Beispiel.yaml")
                        f.writeText(
                            f.readText().replace(
                                old,
                                old + "  locator: { page: 42, requirement: A_90001, keyword: MUSS, link: \"$link\" }\n",
                            ),
                        )
                    },
            ).second
        val out = with.get("bsp-terminal", include = listOf("facts"))
        assertContains(out, "F-BSP-001: Ein Beispielterminal ist gleichzeitig nur mit einem Zugang gepairt. (gemSpec_Beispiel 4.2.1)")
        assertContains(out, "  Fundstelle: A_90001 (MUSS), S. 42, $link")
        val plain = tools().second.get("bsp-terminal", include = listOf("facts"))
        assertTrue("Fundstelle" !in plain, plain)
    }

    @Test
    fun `get other kinds and unknown id`() {
        val t = tools().second
        assertContains(t.get("F-BSP-001"), "F-BSP-001 · fact")
        assertContains(t.get("bsp-terminal-zugang"), "Verbindet: bsp-terminal ↔ bsp-zugang (SICCT)")
        assertContains(t.get("bsp-ein-zugang-je-terminal"), "Betrifft: bsp-terminal, bsp-zugang")
        assertContains(t.get("gemSpec_Beispiel"), "v1.0.0")
        assertContains(t.get("gemSpec_Beispiel"), "Fristen: 2027-01-01 Pflicht für Neuzulassung")
        assertContains(t.get("gibt-es-nicht"), "Nicht gefunden: gibt-es-nicht")
    }

    @Test
    fun `search finds alias, quotes operators and filters by kind`() {
        val t = tools().second
        assertContains(t.search("Beispiel-KT"), "bsp-terminal · device · Beispielterminal — Liest Karten, gepairt mit mehreren Zugängen.")
        assertContains(t.search("Beispiel"), "bsp-zugang")
        listOf("-", "\"", "a AND", "NOT", "foo*bar", "(", "Beispiel-").forEach { t.search(it) } // keine FTS-Syntaxfehler
        assertContains(t.search("Beispielterminal", kind = "fact"), "F-BSP-001")
        assertFalse(t.search("Beispielterminal", kind = "fact").contains("bsp-terminal ·"))
        assertContains(t.search("Beispielterminal", kind = "device"), "bsp-terminal ·")
        assertContains(t.search("mehreren"), "Keine Treffer") // previous-Text ist nicht im Index
        assertContains(t.search("   "), "Leere Suchanfrage")
        val first = t.search("Beispiel", limit = 1)
        assertContains(first, "page=2")
        assertContains(t.search("Beispiel", limit = 1, page = 2), "·")
    }

    @Test
    fun `sources lists all sources without a query and respects at and paging`() {
        val (src, t) = tools()
        assertEquals(
            "gemSpec_Beispiel · Beispiel-Spezifikation · v1.0.0 · Stand 2026-11-28\n$footer",
            t.sources(),
        )
        assertEquals(0, src.archiveCalls)
        assertContains(t.sources(at = "2026-11-27"), "Keine Quellen erfasst.")
        assertContains(t.sources(at = "2026-11-27"), "Stichtag 2026-11-27")
        assertContains(t.sources(page = 2), "Seite 2 existiert nicht")
    }

    @Test
    fun `sources pages through several sources in id order and clamps limit and page`() {
        val dir =
            site { root ->
                val dir = root.resolve("data/sources")
                dir.resolve("gemSpec_Zweite.yaml").writeText(
                    dir
                        .resolve("gemSpec_Beispiel.yaml")
                        .readText()
                        .replace("gemSpec_Beispiel", "gemSpec_Zweite")
                        .replace("factPrefix: BSP", "factPrefix: ZWT")
                        .replace("Beispiel-Spezifikation", "Zweite Spezifikation"),
                )
            }
        val t = tools(dir = dir).second
        val first = t.sources(limit = 1)
        assertContains(first, "gemSpec_Beispiel ·")
        assertFalse(first.contains("gemSpec_Zweite"))
        assertContains(first, "… 1 weitere, weiter mit page=2")
        val second = t.sources(limit = 1, page = 2)
        assertContains(second, "gemSpec_Zweite · Zweite Spezifikation · v1.0.0 · Stand 2026-11-28")
        assertFalse(second.contains("weitere"))
        assertEquals(first, t.sources(limit = 0))
        assertEquals(first, t.sources(limit = 1, page = 0))
        assertContains(t.sources(limit = 100), "gemSpec_Zweite")
    }

    @Test
    fun `sources with old at opens the archive and hides sources retrieved later`() {
        val (src, t) = tools()
        val out = t.sources(at = "2020-01-01")
        assertTrue(src.archiveCalls > 0)
        assertContains(out, "Keine Quellen erfasst.")
        assertContains(out, "Stichtag 2020-01-01")
    }

    @Test
    fun `sources loads only the entries of the requested page`() {
        val dir =
            site { root ->
                val sources = root.resolve("data/sources")
                (1..5).forEach { i ->
                    sources.resolve("gemSpec_S$i.yaml").writeText(
                        sources
                            .resolve("gemSpec_Beispiel.yaml")
                            .readText()
                            .replace("gemSpec_Beispiel", "gemSpec_S$i")
                            .replace("factPrefix: BSP", "factPrefix: S$i"),
                    )
                }
            }
        val inner = localSource(dir.resolve("ti.sqlite"))
        var statements = 0
        val counting =
            object : Source by inner {
                override fun main(): java.sql.Connection =
                    inner.main().let { c ->
                        java.lang.reflect.Proxy.newProxyInstance(
                            c.javaClass.classLoader,
                            arrayOf(java.sql.Connection::class.java),
                        ) { _, m, a ->
                            if (m.name == "prepareStatement") statements++
                            try {
                                m.invoke(c, *(a ?: emptyArray()))
                            } catch (e: java.lang.reflect.InvocationTargetException) {
                                throw e.targetException
                            }
                        } as java.sql.Connection
                    }
            }
        val all = Tools(counting, today)
        all.sources(limit = 50)
        val full = statements
        statements = 0
        all.sources(limit = 1)
        assertTrue(statements < full, "Seite mit 1 Quelle braucht weniger Abfragen als alle 6: $statements < $full")
    }

    @Test
    fun `sources and search survive page overflow`() {
        val t = tools().second
        assertContains(t.sources(limit = 50, page = Int.MAX_VALUE), "Seite ${Int.MAX_VALUE} existiert nicht")
        assertContains(t.search("Beispiel", limit = 50, page = Int.MAX_VALUE), "·")
    }

    @Test
    fun `search at hides entries not yet valid`() {
        val t = tools().second
        assertContains(t.search("Terminal", kind = "component", at = "2005-01-01"), "Keine Treffer")
    }

    @Test
    fun `get_flow resolves steps`() {
        val out = tools().second.getFlow("bsp-karte-lesen")
        assertContains(out, "1. Beispielzugang (bsp-zugang) → Beispielterminal (bsp-terminal) via bsp-terminal-zugang: Leseauftrag")
        assertContains(out, "2. Beispielterminal (bsp-terminal) → Beispielzugang (bsp-zugang)")
        assertContains(out, "Belege: F-BSP-003")
        assertTrue(out.endsWith(footer))
        assertContains(tools().second.getFlow("bsp-terminal"), "kein Ablauf")
        assertContains(tools().second.getFlow("gibt-es-nicht"), "Nicht gefunden")
    }

    @Test
    fun `neighbors lists connections and rules`() {
        val out = tools().second.neighbors("bsp-terminal")
        assertContains(out, "Verbindung: bsp-zugang (bsp-terminal-zugang, SICCT) — Terminal und Zugang sprechen SICCT über das LAN.")
        assertContains(out, "Regel: bsp-ein-zugang-je-terminal (constraint)")
        assertContains(tools().second.neighbors("bsp-ein-zugang-je-terminal"), "keine Komponente")
    }

    @Test
    fun `changes_since reads changes json of newer versions from sibling directories`() {
        val t = tools().second
        val out = t.changesSince("2026.12.0")
        assertContains(out, "v2027.01.0:")
        assertContains(out, "spec: bsp-terminal · component · Rev 2 — Ab 2027 nur ein Zugang.")
        assertContains(out, "korrektur: F-BSP-001 · fact · Rev 2 — Tippfehler.")
        assertFalse(out.contains("v2026.12.0:"))
        assertContains(t.changesSince("2026.11.0"), "archiviert: bsp-altgeraet")
        assertContains(t.changesSince("2027.01.0"), "Keine neueren Versionen")
    }

    @Test
    fun `long answers are truncated and paged`() {
        val dir = site()
        val many =
            (1..300).joinToString(
                ",",
            ) { """{"id":"x-$it","kind":"component","change":"spec","revision":2,"note":"${"n".repeat(60)}"}""" }
        dir.parent
            .resolve("2027.01.0")
            .resolve("changes.json")
            .writeText("""{"version":"2027.01.0","changes":[$many]}""")
        val t = tools(dir = dir).second
        val p1 = t.changesSince("2026.12.0")
        assertTrue(p1.length < Tools.MAX_CHARS + 300, "Länge ${p1.length}")
        assertContains(p1, "weiter mit page=2")
        assertTrue(p1.endsWith(footer))
        assertContains(t.changesSince("2026.12.0", page = 2), "x-")
        assertContains(t.changesSince("2026.12.0", page = 99), "existiert nicht")

        val long = "z".repeat(200)
        DriverManager.getConnection("jdbc:sqlite:${dir.resolve("ti.sqlite")}").use { db ->
            (1..60).forEach {
                db.createStatement().execute("INSERT INTO search (id, name, summary) VALUES ('pad-$it', 'Pad $it', '$long')")
                val cols = "id, name, kind, summary, status, valid_from"
                val sql = "INSERT INTO components ($cols) VALUES ('pad-$it', 'Pad $it', 'device', '$long', 'bestätigt', '2020-01-01')"
                db.createStatement().execute(sql)
            }
        }
        val s = tools(dir = dir).second.search("Pad", limit = 50)
        assertTrue(s.length < Tools.MAX_CHARS + 300)
        assertContains(s, "gekürzt")
    }
}
