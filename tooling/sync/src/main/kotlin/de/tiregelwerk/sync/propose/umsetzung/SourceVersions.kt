package de.tiregelwerk.sync.propose.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.listAt
import java.nio.file.Files
import java.nio.file.Path

/** Gemeinsame Sicht von `draft-facts` und `check --step propose` auf die Quellversionen in `sources.yaml`. */
internal object SourceVersions {
    /** Hat [source] laut [sources] (Inhalt von `sources.yaml`) dieselbe Version wie im Bestand? Ohne Inhalt oder Eintrag: nein. */
    fun same(
        sources: JsonNode?,
        source: String,
    ): Boolean {
        val entry = sources.listAt("sources")?.firstOrNull { it["id"]?.asText() == source } ?: return false

        fun version(key: String) = entry[key]?.asText()?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        val old = version("oldVersion")
        return old != null && old == version("newVersion")
    }

    /** Wie [same], liest aber `sources.yaml` im Lauf [dir]; ohne die Datei: nein. */
    fun same(
        dir: Path,
        source: String,
    ): Boolean {
        val file = dir.resolve("sources.yaml")
        return Files.exists(file) && same(RunFiles.yaml.readTree(file.toFile()), source)
    }
}
