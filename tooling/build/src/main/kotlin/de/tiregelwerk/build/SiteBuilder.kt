package de.tiregelwerk.build

import de.tiregelwerk.model.CatalogLoader
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.copyToRecursively
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.writeText

/** Ergänzt die SQLite-Version um JSON, `changes.json` und die Dateien auf Site-Ebene (Abschnitt 7). */
object SiteBuilder {
    /** CalVer `JJJJ.MM.N` numerisch je Teil vergleichen, nicht lexikografisch. */
    val versionOrder: Comparator<String> =
        Comparator { a, b ->
            val pa = a.split('.')
            val pb = b.split('.')
            (0 until maxOf(pa.size, pb.size))
                .asSequence()
                .map { i ->
                    val x = pa.getOrNull(i)
                    val y = pb.getOrNull(i)
                    when {
                        x == null -> -1
                        y == null -> 1
                        x.toLongOrNull() != null && y.toLongOrNull() != null -> x.toLong().compareTo(y.toLong())
                        else -> x.compareTo(y)
                    }
                }.firstOrNull { it != 0 } ?: 0
        }

    /** [previous]: `v/<version>`-Ordner oder Site-Ordner; ohne Angabe gilt [site]. */
    @OptIn(ExperimentalPathApi::class)
    fun build(
        root: Path,
        site: Path,
        dir: Path,
        previous: Path? = null,
    ) {
        val version = dir.name
        val repo = CatalogLoader.load(root)
        JsonBuilder.build(repo, dir)
        val prev = findPrevious(previous ?: site, version)
        val notes = (items(repo.data, false) + items(repo.archive, true)).associate { it.entry.id to it.entry.lastChange.note }
        val changes = Changes.diff(Changes.read(dir.resolve("entries.json")), prev?.let { Changes.read(it.resolve("entries.json")) }, notes)
        JsonBuilder.write(
            dir.resolve("changes.json"),
            listOfNotNull("version" to version, prev?.let { "previous" to it.name }, "changes" to changes).toMap(),
        )
        writeSiteFiles(root, site)
    }

    /** Dateien auf Site-Ebene aus den vorhandenen `site/v/<version>/`, ohne eine Version zu bauen (`--site-only`). */
    @OptIn(ExperimentalPathApi::class)
    fun writeSiteFiles(
        root: Path,
        site: Path,
    ) {
        val versions =
            site
                .resolve(
                    "v",
                ).listDirectoryEntries()
                .filter { it.isDirectory() }
                .map { it.name }
                .sortedWith(versionOrder.reversed())
        require(versions.isNotEmpty()) { "Keine Version unter ${site.resolve("v")}" }
        JsonBuilder.write(site.resolve("versions.json"), mapOf("latest" to versions.first(), "versions" to versions))
        site.resolve("latest").deleteRecursively()
        site.resolve("v").resolve(versions.first()).copyToRecursively(site.resolve("latest"), followLinks = false)

        root.resolve("schema").takeIf { it.isDirectory() }?.listDirectoryEntries("*.json")?.forEach {
            Files.createDirectories(site.resolve("schema"))
            Files.copy(it, site.resolve("schema").resolve(it.name), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
        site.resolve("runs/latest.json").let { if (!it.exists()) JsonBuilder.write(it, emptyMap<String, Any>()) }
        site.resolve("llms.txt").writeText(LLMS)
        site.resolve("index.html").writeText(HTML)
    }

    /** Neueste Version unterhalb von [version] mit `entries.json`; oder [base] selbst, wenn es ein Versionsordner ist. */
    private fun findPrevious(
        base: Path,
        version: String,
    ): Path? =
        if (Changes.exists(base)) {
            base
        } else {
            base
                .resolve("v")
                .takeIf { it.isDirectory() }
                ?.listDirectoryEntries()
                ?.filter { Changes.exists(it) && versionOrder.compare(it.name, version) < 0 }
                ?.maxWithOrNull(compareBy(versionOrder) { it.name })
        }

    private const val LLMS = """# TI-Regelwerk

Maschinenlesbare, belegte Informationen über die Telematikinfrastruktur (TI): Komponenten, Verbindungen, Abläufe,
Regeln, Fakten und Quellen. Jeder Eintrag verweist auf Fakten mit Quelle; Unbelegtes hat den Status `offen`.

- Aktueller Stand, Übersicht aller Einträge: latest/index.json
- Ein Eintrag: latest/api/<art>/<id>.json (Arten: components, connections, flows, rules, facts, sources)
- Änderungen zur Vorversion: latest/changes.json
- Alle Versionen: versions.json
- JSON-Schemas: schema/
- MCP-Server: für Abfragen mit Stichtag und Suche gibt es einen MCP-Server (siehe README im Repo).
"""

    private const val HTML = """<!doctype html>
<html lang="de">
<head><meta charset="utf-8"><title>TI-Regelwerk</title></head>
<body>
<h1>TI-Regelwerk</h1>
<p>Belegte, maschinenlesbare Informationen über die Telematikinfrastruktur.</p>
<ul>
<li><a href="latest/index.json">latest/index.json</a></li>
<li><a href="versions.json">versions.json</a></li>
<li><a href="llms.txt">llms.txt</a></li>
<li><a href="schema/">schema/</a></li>
</ul>
</body>
</html>
"""
}
