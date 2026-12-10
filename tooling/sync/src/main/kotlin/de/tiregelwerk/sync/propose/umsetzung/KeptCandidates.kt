package de.tiregelwerk.sync.propose.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.listAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import de.tiregelwerk.sync.gemeinsam.umsetzung.Verdicts
import java.nio.file.Files
import java.nio.file.Path

/** Ein belegter Kandidat: [statement] ist die übernommene Aussage (Leerraum vereinheitlicht), [locator] der aus `verified.yaml`, sonst `located.yaml`. */
internal class KeptCandidate(
    val id: String,
    val source: String,
    val section: String,
    val quote: String,
    val statement: String,
    val locator: JsonNode?,
) {
    val requirement: String? get() = locator.str("requirement")
}

/** Gemeinsame Sicht von `assign-ids` und `check --step propose` auf die belegten Kandidaten eines Laufs. */
internal object KeptCandidates {
    private val WS = Regex("\\s+")

    fun norm(s: String?) = s.orEmpty().replace(WS, " ").trim()

    /** Liste [key] der Datei [file]; leer bei leerer Datei. */
    fun list(
        file: Path,
        key: String,
    ): List<JsonNode> {
        val tree = RunFiles.yaml.readTree(file.toFile())
        if (tree == null || tree.isMissingNode || tree.isNull) return emptyList()
        return requireNotNull(tree.listAt(key)) { "${file.fileName}: Liste `$key` fehlt" }
    }

    /** Kandidaten mit Urteil `belegt` oder `teilweise`, in der Reihenfolge von `candidates.yaml`; ohne [requireLocated] darf `located.yaml` fehlen. */
    fun read(
        dir: Path,
        requireLocated: Boolean = true,
    ): List<KeptCandidate> {
        val verified = list(dir.resolve("verified.yaml"), "verified").associateBy { it.str("candidate") }
        val locatedFile = dir.resolve("located.yaml")
        val located =
            (
                if (requireLocated ||
                    Files.exists(locatedFile)
                ) {
                    list(locatedFile, "results")
                } else {
                    emptyList()
                }
            ).associateBy { it.str("candidate") }
        val seen = mutableSetOf<String>()
        return list(dir.resolve("candidates.yaml"), "candidates").mapNotNull { n ->
            val id = n.str("id") ?: throw IllegalArgumentException("candidates.yaml: Kandidat ohne id")
            require(seen.add(id)) { "candidates.yaml: Kandidat $id doppelt" }
            val v = verified[id]
            if (v.str("verdict") !in Verdicts.KEPT) return@mapNotNull null
            val source = n.str("source").orEmpty()
            require(RunFiles.SOURCE_ID.matches(source)) { "Ungültige Quellen-ID bei $id: $source" }
            val locator = v?.get("locator")?.takeIf { it.isObject } ?: located[id]?.get("locator")?.takeIf { it.isObject }
            val statement = Verdicts.adoptedStatement(v.str("verdict"), n.str("statement"), v.str("suggestedStatement"))
            KeptCandidate(id, source, n.str("section").orEmpty(), n.str("quote").orEmpty(), norm(statement), locator)
        }
    }
}
