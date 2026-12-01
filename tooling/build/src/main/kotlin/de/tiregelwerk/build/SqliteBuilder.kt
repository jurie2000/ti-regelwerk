package de.tiregelwerk.build

import de.tiregelwerk.model.Catalog
import de.tiregelwerk.model.CatalogLoader
import de.tiregelwerk.model.Entry
import de.tiregelwerk.model.ModelEntry
import de.tiregelwerk.model.Status
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.time.LocalDate

/** Schreibt `ti.sqlite` (data/) und `ti-archive.sqlite` (archive/) mit gleichen Tabellen (Abschnitt 7). */
object SqliteBuilder {
    private val versionPattern = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")

    // Gemeinsame Spalten jedes Eintrags: Revision und letzte Änderung (5.4).
    private const val META = "revision INTEGER, change_type TEXT, change_date TEXT, change_note TEXT"
    private const val VALID = "status TEXT, valid_from TEXT, valid_until TEXT"
    private const val SCHEMA = """
        CREATE TABLE sources (id TEXT PRIMARY KEY, fact_prefix TEXT, title TEXT, url TEXT, version TEXT,
            retrieved TEXT, sha256 TEXT, deadlines TEXT, $META);
        CREATE TABLE facts (id TEXT PRIMARY KEY, source TEXT, section TEXT, statement TEXT, status TEXT, locator TEXT, $META);
        CREATE TABLE components (id TEXT PRIMARY KEY, name TEXT, kind TEXT, summary TEXT, description TEXT,
            aliases TEXT, $VALID, $META);
        CREATE TABLE connections (id TEXT PRIMARY KEY, a TEXT, b TEXT, protocol TEXT, summary TEXT, description TEXT,
            $VALID, $META);
        CREATE TABLE flows (id TEXT PRIMARY KEY, name TEXT, summary TEXT, description TEXT, $VALID, $META);
        CREATE TABLE flow_steps (flow_id TEXT, n INTEGER, from_id TEXT, to_id TEXT, via TEXT, message TEXT,
            PRIMARY KEY (flow_id, n));
        CREATE TABLE rules (id TEXT PRIMARY KEY, kind TEXT, summary TEXT, description TEXT, subjects TEXT, $VALID, $META);
        CREATE TABLE based_on (entity_id TEXT, fact_id TEXT, PRIMARY KEY (entity_id, fact_id));
        CREATE TABLE states (entity_id TEXT, valid_from TEXT, valid_until TEXT, status TEXT, name TEXT, summary TEXT,
            description TEXT, aliases TEXT, protocol TEXT, based_on TEXT);
        CREATE INDEX states_entity ON states (entity_id, valid_from);
        CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT);
        CREATE VIRTUAL TABLE search USING fts5(id, name, summary, aliases, statement);
    """

    /**
     * Lädt `data/` und `archive/` aus [root], schreibt nach `<site>/v/<version>/` und gibt das Verzeichnis zurück.
     * [version] und [date] ersetzen Version und Datum aus `data/meta.yaml` (Release-Workflow, Version aus dem Tag).
     */
    fun build(
        root: Path,
        site: Path,
        version: String? = null,
        date: LocalDate? = null,
    ): Path {
        val repo = CatalogLoader.load(root)
        val stored = requireNotNull(repo.data.meta) { "data/meta.yaml fehlt" }
        val meta = stored.copy(version = version ?: stored.version, date = date ?: stored.date)
        val v = meta.version
        require(versionPattern.matches(v)) { "Ungültige Version: $v" }
        val dir = site.resolve("v").resolve(v)
        Files.createDirectories(dir)
        write(dir.resolve("ti.sqlite"), repo.data, indexRetired = false, meta)
        write(dir.resolve("ti-archive.sqlite"), repo.archive, indexRetired = true, meta)
        return dir
    }

    private fun write(
        file: Path,
        c: Catalog,
        indexRetired: Boolean,
        meta: de.tiregelwerk.model.Meta?,
    ) {
        Files.deleteIfExists(file)
        DriverManager.getConnection("jdbc:sqlite:$file").use { db ->
            db.autoCommit = false
            db.createStatement().use { s -> SCHEMA.split(';').filter { it.isNotBlank() }.forEach(s::execute) }
            fill(db, c, indexRetired)
            // Version, Datum und Archivgrenze der Daten für den MCP-Server.
            meta?.let {
                db.insert("meta", "version", it.version)
                db.insert("meta", "date", it.date.toString())
                db.insert("meta", "archive_after_months", it.archiveAfterMonths.toString())
            }
            db.commit()
        }
    }

    private fun Connection.insert(
        table: String,
        vararg values: Any?,
    ) {
        val marks = values.joinToString(",") { "?" }
        prepareStatement("INSERT OR IGNORE INTO $table VALUES ($marks)").use { st ->
            values.forEachIndexed { i, v -> st.setObject(i + 1, v) }
            st.executeUpdate()
        }
    }

    private fun json(v: Any?) = v?.let(jsonMapper::writeValueAsString)

    private val jsonMapper =
        com.fasterxml.jackson.databind
            .ObjectMapper()
            .findAndRegisterModules()

    private fun Entry.meta() = arrayOf<Any?>(revision, lastChange.type.name.lowercase(), lastChange.date.toString(), lastChange.note)

    private fun ModelEntry.valid() = arrayOf<Any?>(status.label(), validFrom.toString(), validUntil?.toString())

    private fun Enum<*>.label() = name.lowercase().replace("bestaetigt", "bestätigt")

    private fun fill(
        db: Connection,
        c: Catalog,
        indexRetired: Boolean,
    ) {
        c.sources.forEach {
            db.insert(
                "sources",
                it.id,
                it.factPrefix,
                it.title,
                it.url,
                it.version,
                it.retrieved.toString(),
                it.sha256,
                json(it.deadlines),
                *it.meta(),
            )
            db.insert("search", it.id, it.title, null, null, null)
        }
        c.facts.forEach {
            db.insert("facts", it.id, it.source, it.section, it.statement, it.status?.label(), json(it.locator), *it.meta())
            if (indexRetired || it.status != Status.ENTFALLEN) db.insert("search", it.id, null, null, null, it.statement)
        }
        c.components.forEach {
            db.insert(
                "components",
                it.id,
                it.name,
                it.kind.name.lowercase(),
                it.summary,
                it.description,
                json(it.aliases),
                *it.valid(),
                *it.meta(),
            )
        }
        c.connections.forEach {
            db.insert(
                "connections",
                it.id,
                it.a.component,
                it.b.component,
                it.protocol,
                it.summary,
                it.description,
                *it.valid(),
                *it.meta(),
            )
        }
        c.flows.forEach { f ->
            db.insert("flows", f.id, f.name, f.summary, f.description, *f.valid(), *f.meta())
            f.steps.forEach { s ->
                db.insert("flow_steps", f.id, s.n, s.from, s.to, s.via, s.message)
                s.basedOn.forEach { db.insert("based_on", f.id, it) }
            }
        }
        c.rules.forEach {
            db.insert("rules", it.id, it.kind.name.lowercase(), it.summary, it.description, json(it.subjects), *it.valid(), *it.meta())
        }
        val seen = mutableSetOf<String>()
        c.modelEntries.forEach { m ->
            // Gleiche ID mehrfach (Archivdateien je Jahr, 5.5): erste Datei ist der Eintrag, die übrigen sind frühere Stände.
            val first = seen.add(m.id)
            if (!first) {
                db.insert(
                    "states",
                    m.id,
                    m.validFrom.toString(),
                    m.validUntil?.toString(),
                    m.status.label(),
                    m.name,
                    m.summary,
                    m.description,
                    json(m.aliases),
                    m.protocol,
                    json(m.basedOn),
                )
            }
            m.basedOn.forEach { db.insert("based_on", m.id, it) }
            // Nur der aktuelle, nicht entfallene Stand wird durchsucht (im Archiv auch Entfallenes), previous nie.
            if (first && (indexRetired || m.status != Status.ENTFALLEN)) {
                db.insert("search", m.id, m.name, m.summary, m.aliases.joinToString(" ").ifEmpty { null }, null)
            }
            m.previous.forEach {
                db.insert(
                    "states",
                    m.id,
                    it.validFrom.toString(),
                    it.validUntil.toString(),
                    it.status.label(),
                    it.name,
                    it.summary,
                    it.description,
                    json(it.aliases),
                    it.protocol,
                    json(it.basedOn),
                )
            }
        }
    }
}
