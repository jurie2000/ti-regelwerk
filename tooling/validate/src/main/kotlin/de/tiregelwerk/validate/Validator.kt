package de.tiregelwerk.validate

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.JsonNode
import com.networknt.schema.JsonSchema
import com.networknt.schema.JsonSchemaFactory
import com.networknt.schema.SpecVersion
import de.tiregelwerk.model.CatalogLoader
import de.tiregelwerk.model.Component
import de.tiregelwerk.model.Connection
import de.tiregelwerk.model.Fact
import de.tiregelwerk.model.Flow
import de.tiregelwerk.model.Meta
import de.tiregelwerk.model.ModelEntry
import de.tiregelwerk.model.Rule
import de.tiregelwerk.model.Source
import de.tiregelwerk.model.Status
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.relativeTo

enum class Severity { ERROR, HINT }

/** Eine Meldung im Format `datei:feld: Meldung`. */
data class Finding(
    val file: String,
    val field: String,
    val message: String,
    val severity: Severity = Severity.ERROR,
) {
    override fun toString() = "$file:$field: $message"
}

/** Meldung für eine nicht lesbare Datei; mit Zeile und Spalte, wenn der Parser sie kennt, sonst mit dem Fehlertyp. */
internal fun unreadable(
    file: String,
    e: Exception,
): Finding {
    val parse = e as? JsonProcessingException
    val where = parse?.location?.takeIf { it.lineNr > 0 }?.let { "Zeile ${it.lineNr}, Spalte ${it.columnNr}" } ?: "$"
    val why = (parse?.originalMessage ?: e.message)?.lineSequence()?.firstOrNull { it.isNotBlank() } ?: e.javaClass.simpleName
    return Finding(file, where, "nicht lesbar: $why")
}

/** Ein geladener Eintrag samt Dateipfad (relativ zur Repo-Wurzel) und Herkunft. */
private class Item<out T>(
    val file: String,
    val archived: Boolean,
    val v: T,
)

private enum class Kind { FACT, SOURCE, COMPONENT, CONNECTION, MODEL }

private class Ref(
    val field: String,
    val id: String,
    val kind: Kind,
)

object Validator {
    private val hosts = setOf("gematik.de", "fachportal.gematik.de", "gemspec.gematik.de")
    private val vagueStart = Regex("^(Dies\\w*|Siehe)\\b")

    /** Prüft `data/` und `archive/` unter [root]; Schemas liegen standardmäßig in `<root>/schema`. */
    fun validate(
        root: Path,
        schemaDir: Path = root.resolve("schema"),
        today: LocalDate = LocalDate.now(),
    ): List<Finding> = Run(root, schemaDir, today).also { it.run() }.out

    private class Run(
        val root: Path,
        schemaDir: Path,
        val today: LocalDate,
    ) {
        val out = mutableListOf<Finding>()
        private val factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
        private val schemas = mutableMapOf<String, JsonSchema>()
        private val schemaPath = schemaDir
        private var meta: Meta? = null
        private val sources = mutableListOf<Item<Source>>()
        private val facts = mutableListOf<Item<Fact>>()
        private val models = mutableListOf<Item<ModelEntry>>()

        private fun err(
            f: String,
            field: String,
            msg: String,
            severity: Severity = Severity.ERROR,
        ) = out.add(Finding(f, field, msg, severity))

        private fun err(
            i: Item<*>,
            field: String,
            msg: String,
        ) = err(i.file, field, msg)

        fun run() {
            load()
            ids()
            references()
            models.forEach { modelChecks(it) }
            sources.forEach { sourceChecks(it) }
            facts.forEach { f ->
                val s = f.v.statement
                if (s.length > DataLint.MAX_STATEMENT) err(f, "statement", "länger als ${DataLint.MAX_STATEMENT} Zeichen")
                if (vagueStart.containsMatchIn(s)) err(f, "statement", "nicht ohne Kontext verständlich (Anfang 'Dies…'/'Siehe')")
                locatorChecks(f)
            }
        }

        /** `locator.link`: https, erlaubte Domain, nicht `latest` und zur Quelle (Version) des Fakts passend. */
        private fun locatorChecks(f: Item<Fact>) {
            val loc = f.v.locator ?: return
            loc.section?.takeIf { it != f.v.section }?.let { err(f, "locator.section", "weicht von section '${f.v.section}' ab") }
            val link = loc.link ?: return
            val uri = runCatching { URI(link) }.getOrNull()
            if (uri?.scheme != "https" || uri.host !in hosts) {
                err(f, "locator.link", "muss https auf gematik.de, fachportal.gematik.de oder gemspec.gematik.de zeigen")
                return
            }
            if ("/latest/" in link) err(f, "locator.link", "darf nicht 'latest' enthalten, Version auflösen")
            val source = sources.firstOrNull { it.v.id == f.v.source }?.v ?: return

            fun base(u: String) = u.substringBefore('#').trimEnd('/')
            if (!base(link).startsWith(base(source.url))) {
                err(f, "locator.link", "gehört nicht zur Quelle '${source.id}' in Version ${source.version} (${source.url})")
            }
        }

        // Laden und Prüfung 1 (Schema)

        private fun load() {
            val data = root.resolve("data")
            tree(data, false)
            val archive = root.resolve("archive")
            if (archive.isDirectory()) {
                Files
                    .list(archive)
                    .use { s ->
                        s.filter { it.isDirectory() }.sorted().toList()
                    }.forEach { tree(it, true) }
            }
        }

        private fun tree(
            base: Path,
            archived: Boolean,
        ) {
            base.resolve("meta.yaml").takeIf { it.exists() }?.let { f -> read(f, "meta", Meta::class.java).forEach { meta = it.v } }
            sources += read(base.resolve("sources"), "source", Source::class.java, archived)
            facts += read(base.resolve("facts"), "fact", Fact::class.java, archived)
            val m = base.resolve("model")
            models += read(m.resolve("components"), "component", Component::class.java, archived)
            models += read(m.resolve("connections"), "connection", Connection::class.java, archived)
            models += read(m.resolve("flows"), "flow", Flow::class.java, archived)
            models += read(m.resolve("rules"), "rule", Rule::class.java, archived)
        }

        private fun <T : Any> read(
            path: Path,
            schema: String,
            type: Class<T>,
            archived: Boolean = false,
        ): List<Item<T>> {
            val files =
                when {
                    path.isDirectory() -> Files.list(path).use { s -> s.filter { it.extension == "yaml" }.sorted().toList() }
                    path.exists() -> listOf(path)
                    else -> emptyList()
                }
            return files.flatMap { file ->
                val name = file.relativeTo(root).toString()
                try {
                    val tree = CatalogLoader.yaml.readTree(file.toFile())
                    val nodes: List<JsonNode> = if (tree.isArray) tree.toList() else listOf(tree)
                    nodes.mapNotNull { node ->
                        val problems = schema(schema).validate(node)
                        problems.forEach { err(name, it.instanceLocation.toString(), it.message) }
                        if (problems.isEmpty()) Item(name, archived, CatalogLoader.yaml.treeToValue(node, type)) else null
                    }
                } catch (e: Exception) {
                    out.add(unreadable(name, e))
                    emptyList()
                }
            }
        }

        private fun schema(name: String) = schemas.getOrPut(name) { factory.getSchema(Files.readString(schemaPath.resolve("$name.json"))) }

        // Prüfung 2 (IDs)

        private fun ids() {
            val entries = sources.map { it to it.v.id } + facts.map { it to it.v.id } + models.map { it to it.v.id }
            entries
                .groupBy { it.second }
                .filter {
                    it.value.size > 1 &&
                        !archivedStates(
                            it.value.map { e ->
                                e.first
                            },
                        )
                }.forEach { (id, list) ->
                    list.drop(1).forEach { err(it.first, "id", "ID '$id' doppelt vergeben (zuerst in ${list.first().first.file})") }
                }
            (sources.map { it as Item<*> to it.v.id } + models.map { it to it.v.id }).forEach { (i, id) ->
                if (Path.of(i.file).nameWithoutExtension != id) err(i, "id", "Dateiname muss der ID '$id' entsprechen")
            }
            sources.groupBy { it.v.factPrefix }.filter { it.value.size > 1 }.forEach { (p, list) ->
                list.drop(1).forEach { err(it, "factPrefix", "factPrefix '$p' doppelt (auch in ${list.first().file})") }
            }
            val bySource = sources.associateBy { it.v.id }
            facts.forEach { f ->
                if (Path.of(f.file).nameWithoutExtension !=
                    f.v.source
                ) {
                    err(f, "source", "Fakten-Datei muss wie die Quelle '${f.v.source}' heißen")
                }
                val prefix = bySource[f.v.source]?.v?.factPrefix
                if (prefix != null && !f.v.id.startsWith("F-$prefix-")) err(f, "id", "Fakten-ID muss mit 'F-$prefix-' beginnen")
            }
        }

        /** Erlaubt: ein Modell-Eintrag in `data/` plus Archivdateien gleicher ID, die frühere Stände (5.5) tragen. */
        private fun archivedStates(items: List<Item<*>>) =
            items.all { it.v is ModelEntry } && items.count { !it.archived } <= 1 && items.map { it.v!!::class }.distinct().size == 1

        // Prüfungen 3, 4 (Schema: basedOn minItems), 6 (Verweise auf entfallene), 10 (data → archive)

        private fun refs(v: Any): List<Ref> =
            when (v) {
                is Fact -> listOf(Ref("source", v.source, Kind.SOURCE))
                is ModelEntry -> modelRefs(v)
                else -> emptyList()
            }

        private fun modelRefs(m: ModelEntry): List<Ref> {
            val own = m.basedOn.map { Ref("basedOn", it, Kind.FACT) }
            val old = m.previous.flatMapIndexed { n, p -> p.basedOn.map { Ref("previous[$n].basedOn", it, Kind.FACT) } }
            val extra =
                when (m) {
                    is Connection ->
                        listOf(
                            Ref("a.component", m.a.component, Kind.COMPONENT),
                            Ref("b.component", m.b.component, Kind.COMPONENT),
                        )
                    is Rule -> m.subjects.mapIndexed { n, s -> Ref("subjects[$n]", s, Kind.MODEL) }
                    is Flow ->
                        m.steps.flatMapIndexed { n, s ->
                            listOf(
                                Ref("steps[$n].from", s.from, Kind.COMPONENT),
                                Ref("steps[$n].to", s.to, Kind.COMPONENT),
                                Ref("steps[$n].via", s.via, Kind.CONNECTION),
                            ) +
                                s.basedOn.map { Ref("steps[$n].basedOn", it, Kind.FACT) }
                        }
                    else -> emptyList()
                }
            return own + old + extra
        }

        private fun references() {
            // Bei gleicher ID (Archivstand eines Eintrags aus data/) gilt der Eintrag in data/.
            val current = models.sortedByDescending { it.archived }
            val index: Map<Kind, Map<String, Item<*>>> =
                mapOf(
                    Kind.FACT to facts.associateBy { it.v.id },
                    Kind.SOURCE to sources.associateBy { it.v.id },
                    Kind.COMPONENT to current.filter { it.v is Component }.associateBy { it.v.id },
                    Kind.CONNECTION to current.filter { it.v is Connection }.associateBy { it.v.id },
                    Kind.MODEL to current.associateBy { it.v.id },
                )
            (facts + models).forEach { item ->
                refs(item.v).forEach { r ->
                    val target = index.getValue(r.kind)[r.id]
                    val t = target?.v
                    when {
                        target == null -> err(item, r.field, "Verweis auf unbekannte ${r.kind.name.lowercase()} '${r.id}'")
                        !item.archived && target.archived -> err(item, r.field, "data/ verweist auf archive/ ('${r.id}')")
                        t is ModelEntry &&
                            item.v is ModelEntry &&
                            t.status == Status.ENTFALLEN &&
                            t.validUntil != null &&
                            t.validUntil!! < item.v.validFrom ->
                            err(item, r.field, "'${r.id}' ist zum validFrom (${item.v.validFrom}) schon entfallen")
                    }
                    if (target != null) startsBefore(item, target, r)
                }
            }
        }

        /**
         * Ein aktueller Modell-Eintrag darf nicht früher beginnen als der Eintrag, auf den er zeigt (Komponente, Verbindung,
         * Regel-Subjekt). Maßgeblich ist der erste Beginn des Ziels, auch vor einem `spec`-Stand (`previous`, auch im Archiv); frühere Stände
         * des prüfenden Eintrags und archivierte Einträge bleiben außen vor.
         */
        private fun startsBefore(
            item: Item<*>,
            target: Item<*>,
            r: Ref,
        ) {
            val m = item.v as? ModelEntry ?: return
            val t = target.v as? ModelEntry ?: return
            if (r.kind == Kind.FACT || r.kind == Kind.SOURCE || item.archived || target.archived) return
            // Frühere Stände können nach archive/ gewandert sein: alle Einträge gleicher ID und Art zählen.
            val start =
                models
                    .map { it.v }
                    .filter { it.id == t.id && it::class == t::class }
                    .flatMap { e ->
                        e.previous.map { it.validFrom } +
                            e.validFrom
                    }.min()
            if (m.validFrom < start) {
                err(item, r.field, "validFrom (${m.validFrom}) liegt vor dem Beginn von '${r.id}' ($start)")
            }
        }

        // Prüfungen 5, 6, 8, 9 und Archivhinweis

        private fun modelChecks(i: Item<ModelEntry>) {
            val m = i.v
            if (m.validUntil != null && m.validFrom > m.validUntil!!) err(i, "validUntil", "validUntil liegt vor validFrom")
            // Archivierte Altstände (5.5) tragen validUntil auch ohne Status 'entfallen'.
            val mismatch =
                if (i.archived) {
                    m.status == Status.ENTFALLEN && m.validUntil == null
                } else {
                    (m.status == Status.ENTFALLEN) !=
                        (m.validUntil != null)
                }
            if (mismatch) {
                err(i, "validUntil", "Status 'entfallen' und validUntil gehören zusammen")
            }
            if (m.summary.length > 120 ||
                '\n' in m.summary.trim()
            ) {
                err(i, "summary", "summary muss einzeilig und höchstens 120 Zeichen lang sein")
            }
            m.previous.forEachIndexed { n, p ->
                if (p.validFrom > p.validUntil) err(i, "previous[$n].validUntil", "validUntil liegt vor validFrom")
                if (p.summary != null &&
                    (p.summary!!.length > 120 || '\n' in p.summary!!.trim())
                ) {
                    err(i, "previous[$n].summary", "summary muss einzeilig und höchstens 120 Zeichen lang sein")
                }
            }
            if ((m.description?.length ?: 0) > 1500) err(i, "description", "länger als 1500 Zeichen")
            if (m is Component &&
                m.kind.name in setOf("DEVICE", "SERVICE") &&
                m.aliases.isEmpty()
            ) {
                err(i, "aliases", "mindestens ein Alias bei device/service")
            }
            if (m is Flow) {
                if (m.steps.map { it.n } != (1..m.steps.size).toList()) err(i, "steps", "n muss lückenlos bei 1 beginnen")
                val conns = (models.map { it.v }.filterIsInstance<Connection>()).associateBy { it.id }
                m.steps.forEachIndexed { n, s ->
                    val c = conns[s.via] ?: return@forEachIndexed
                    if (setOf(c.a.component, c.b.component) !=
                        setOf(s.from, s.to)
                    ) {
                        err(i, "steps[$n].via", "'${s.via}' verbindet nicht genau '${s.from}' und '${s.to}'")
                    }
                }
            }
            val sorted = m.previous.sortedBy { it.validFrom }
            val starts = sorted.drop(1).map { it.validFrom } + m.validFrom
            sorted.zip(starts).forEach { (p, next) ->
                if (p.validUntil.plusDays(1) !=
                    next
                ) {
                    err(
                        i,
                        "previous",
                        "Stand bis ${p.validUntil} schließt nicht lückenlos an $next an (validUntil = Tag vor validFrom)",
                    )
                }
            }
            val months = (meta?.archiveAfterMonths ?: 24).toLong()
            val ended = if (m.status == Status.ENTFALLEN) m.validUntil else null
            if (!i.archived &&
                ended != null &&
                ended.plusMonths(months).isBefore(today)
            ) {
                err(i.file, "id", "Hinweis: könnte archiviert werden (entfallen seit $ended)", Severity.HINT)
            }
            m.previous.forEachIndexed { n, p ->
                if (!i.archived &&
                    p.validUntil.plusMonths(months).isBefore(today)
                ) {
                    err(i.file, "previous[$n]", "Hinweis: könnte archiviert werden (bis ${p.validUntil})", Severity.HINT)
                }
            }
        }

        // Prüfung 7

        private fun sourceChecks(i: Item<Source>) {
            val uri = runCatching { URI(i.v.url) }.getOrNull()
            if ("/latest/" in i.v.url) err(i, "url", "url darf nicht 'latest' enthalten, Version auflösen")
            if (uri?.host !in hosts) err(i, "url", "Domain muss gematik.de, fachportal.gematik.de oder gemspec.gematik.de sein")
        }
    }
}
