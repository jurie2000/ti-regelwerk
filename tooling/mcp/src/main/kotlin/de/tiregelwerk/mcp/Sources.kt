package de.tiregelwerk.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.Connection
import java.sql.DriverManager
import java.time.LocalDate
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText

/** SQLite-Quelle: Datenbankdateien werden erst beim ersten Zugriff geöffnet, das Archiv nur über [archiveFile]. */
class SqliteSource(
    private val mainFile: Path,
    private val archiveFile: () -> Path?,
    private val versionList: () -> List<String>,
    private val changesOf: (String) -> String?,
    fallbackVersion: String = "unbekannt",
) : Source {
    private val main by lazy { DriverManager.getConnection("jdbc:sqlite:$mainFile") }
    private val arc by lazy { archiveFile()?.let { DriverManager.getConnection("jdbc:sqlite:$it") } }
    private val meta by lazy { main.meta() }
    override val version = meta["version"] ?: fallbackVersion
    override val date: LocalDate = meta["date"]?.let(LocalDate::parse) ?: LocalDate.now()
    override val archiveAfterMonths = meta["archive_after_months"]?.toInt() ?: 24

    override fun main(): Connection = main

    override fun archive(): Connection? = arc

    override fun versions() = versionList()

    override fun changes(version: String) = changesOf(version)
}

/** Lokale `--data`-Datei: Archiv und `changes.json` kommen aus dem Nachbarverzeichnis (`<…>/v/<version>/`). */
fun localSource(file: Path): SqliteSource {
    val dir = file.toAbsolutePath().parent
    val all = dir.parent

    fun changes(v: String) =
        all
            .resolve(v)
            .resolve("changes.json")
            .takeIf { it.exists() }
            ?.readText()
    return SqliteSource(
        file,
        { dir.resolve("ti-archive.sqlite").takeIf { it.exists() } },
        { all.listDirectoryEntries().filter { it.isDirectory() && it.resolve("changes.json").exists() }.map { it.fileName.toString() } },
        ::changes,
        dir.fileName.toString(),
    )
}

/** Pages-Quelle: `ti.sqlite` (und nur bei Bedarf `ti-archive.sqlite`) werden unter [cache]/<version>/ abgelegt und wiederverwendet. */
class Remote(
    base: String,
    private val cache: Path,
) {
    private val base = base.trimEnd('/') + "/"
    private val versionFormat = Regex("""^[0-9]{4}\.[0-9]{2}\.(0|[1-9][0-9]?)$""")
    private val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()

    private fun fetch(path: String): ByteArray? {
        val r = http.send(HttpRequest.newBuilder(URI.create(base + path)).build(), HttpResponse.BodyHandlers.ofByteArray())
        return when (r.statusCode()) {
            200 -> r.body()
            404 -> null
            else -> error("HTTP ${r.statusCode()} für $base$path")
        }
    }

    private fun versions() =
        fetch("versions.json")
            ?.let {
                Json
                    .parseToJsonElement(String(it))
                    .jsonObject["versions"]!!
                    .jsonArray
                    .map { v -> v.jsonPrimitive.content }
            }.orEmpty()

    private fun download(
        version: String,
        name: String,
    ): Path? {
        // Die Version wird zum Pfad im Cache: nur JJJJ.MM.N bzw. JJJJ.KW.N zulassen.
        require(versionFormat.matches(version)) { "Ungültige Version: $version" }
        val target = cache.resolve(version).resolve(name)
        if (!target.exists()) {
            val bytes = fetch("v/$version/$name") ?: return null
            Files.createDirectories(target.parent)
            val tmp = Files.createTempFile(target.parent, name, ".part")
            Files.write(tmp, bytes)
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
        return target
    }

    fun source(version: String?): SqliteSource {
        val v = version ?: versions().maxWithOrNull(Tools::cmp) ?: cachedLatest() ?: error("Keine Version auf $base gefunden")
        val file = download(v, "ti.sqlite") ?: error("v/$v/ti.sqlite nicht gefunden")
        return SqliteSource(file, { download(v, "ti-archive.sqlite") }, ::versions, { fetch("v/$it/changes.json")?.let(::String) }, v)
    }

    private fun cachedLatest() =
        cache
            .takeIf { it.exists() }
            ?.listDirectoryEntries()
            ?.map { it.fileName.toString() }
            ?.maxWithOrNull(Tools::cmp)
}
