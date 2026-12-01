package de.tiregelwerk.mcp

import com.sun.net.httpserver.HttpServer
import de.tiregelwerk.build.SqliteBuilder
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.io.path.copyTo
import kotlin.io.path.exists
import kotlin.io.path.relativeTo
import kotlin.io.path.walk
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RemoteTest {
    @Test
    fun `downloads newest version into cache, reuses it and loads the archive only on demand`() {
        val fixtures = Path.of("../model/src/test/resources/fixtures").toAbsolutePath().normalize()
        val root = Files.createTempDirectory("repo")
        for ((from, to) in listOf(fixtures to root, Path.of("../../schema").toAbsolutePath().normalize() to root.resolve("schema"))) {
            from.walk().filter { Files.isRegularFile(it) }.forEach {
                val target = to.resolve(it.relativeTo(from).toString())
                Files.createDirectories(target.parent)
                it.copyTo(target)
            }
        }
        val site = root.resolve("site")
        SqliteBuilder.build(root, site)
        val hits = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val path = ex.requestURI.path
            hits += path
            val file = if (path == "/versions.json") null else site.resolve(path.removePrefix("/"))
            val body =
                if (path ==
                    "/versions.json"
                ) {
                    """{"latest":"2026.12.0","versions":["2026.12.0"]}""".toByteArray()
                } else {
                    file?.takeIf { it.exists() }?.let(Files::readAllBytes)
                }
            ex.sendResponseHeaders(if (body == null) 404 else 200, if (body == null) -1 else body.size.toLong())
            body?.let { ex.responseBody.use { o -> o.write(it) } } ?: ex.close()
        }
        server.start()
        try {
            val cache = Files.createTempDirectory("cache")
            val base = "http://127.0.0.1:${server.address.port}/"
            val src = Remote(base, cache).source(null)
            val t = Tools(src, LocalDate.parse("2026-11-28"))
            assertEquals("2026.12.0", src.version)
            assertContains(t.get("bsp-zugang"), "Beispielzugang")
            assertFalse(hits.any { it.endsWith("ti-archive.sqlite") }, "Archiv nicht geladen bei heutigem Datum")
            assertContains(t.get("bsp-altgeraet", at = "2020-01-01"), "Altgerät")
            assertTrue(cache.resolve("2026.12.0/ti-archive.sqlite").exists(), "Archiv im Cache neben ti.sqlite")

            hits.clear()
            Remote(base, cache).source("2026.12.0").also { Tools(it).get("bsp-zugang") }
            assertFalse(hits.any { it.endsWith("ti.sqlite") }, "ti.sqlite kommt aus dem Cache")
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `rejects a version that is not JJJJ KW N before touching cache or network`() {
        val cache = Files.createTempDirectory("cache").resolve("c")
        listOf("../x", "2026.49", "2026.49.0/..").forEach { v ->
            val e = assertFailsWith<IllegalArgumentException>(v) { Remote("http://127.0.0.1:1/", cache).source(v) }
            assertEquals("Ungültige Version: $v", e.message)
        }
        assertFalse(cache.exists())
        assertFalse(cache.parent.resolve("x").exists())
    }
}
