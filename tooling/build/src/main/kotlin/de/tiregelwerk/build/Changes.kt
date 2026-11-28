package de.tiregelwerk.build

import com.fasterxml.jackson.module.kotlin.readValue
import java.nio.file.Path
import kotlin.io.path.exists

/** Eine Zeile aus `entries.json`. */
internal data class Snap(
    val id: String,
    val kind: String,
    val revision: Int,
    val change: String,
    val status: String? = null,
    val archived: Boolean = false,
)

/** Diff zweier `entries.json`-Stände: neu, spec, korrektur, entfallen, archiviert (Abschnitt 7). */
internal object Changes {
    fun read(file: Path): List<Snap> = JsonBuilder.mapper.readValue(file.toFile())

    fun diff(
        current: List<Snap>,
        previous: List<Snap>?,
        notes: Map<String, String?>,
    ): List<Map<String, Any>> {
        val old = previous?.associateBy { it.id }
        return current
            .mapNotNull { s ->
                val p = old?.get(s.id)
                val change =
                    when {
                        s.archived -> "archiviert".takeIf { p != null && !p.archived }
                        p == null -> "neu"
                        s.status == "entfallen" && p.status != "entfallen" -> "entfallen"
                        s.revision > p.revision -> s.change
                        else -> null
                    } ?: return@mapNotNull null
                val note = notes[s.id].takeIf { change != "neu" && change != "archiviert" }
                listOfNotNull(
                    "id" to s.id,
                    "kind" to s.kind,
                    "change" to change,
                    "revision" to s.revision,
                    note?.let { "note" to it },
                ).toMap()
            }.sortedWith(compareBy({ it["kind"] as String }, { it["id"] as String }))
    }

    fun exists(dir: Path?): Boolean = dir != null && dir.resolve("entries.json").exists()
}
