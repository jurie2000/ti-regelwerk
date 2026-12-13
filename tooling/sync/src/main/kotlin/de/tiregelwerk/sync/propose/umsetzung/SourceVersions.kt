package de.tiregelwerk.sync.propose.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.listAt
import java.nio.file.Files
import java.nio.file.Path

/** Gemeinsame Sicht von `draft-facts` und `check --step propose` auf `sources.yaml` und `scope.yaml` eines Laufs. */
internal object SourceVersions {
    /** Eine Version darf in eine Datei, wenn sie nur diese Zeichen hat (keine Zeilenumbrüche, kein YAML-Sonderzeichen). */
    private val VERSION = Regex("[0-9A-Za-z._+-]{1,40}")

    private fun entry(
        sources: JsonNode?,
        source: String,
    ): JsonNode? = sources.listAt("sources")?.firstOrNull { it["id"]?.asText() == source }

    private fun text(
        entry: JsonNode?,
        key: String,
    ) = entry
        ?.get(key)
        ?.asText()
        ?.trim()
        ?.takeIf { it.isNotEmpty() && it != "null" }

    /** Hat [source] laut [sources] (Inhalt von `sources.yaml`) dieselbe Version wie im Bestand? Ohne Inhalt oder Eintrag: nein. */
    fun same(
        sources: JsonNode?,
        source: String,
    ): Boolean {
        val entry = entry(sources, source)
        val old = text(entry, "oldVersion")
        return old != null && old == text(entry, "newVersion")
    }

    /** `status` der Quelle in `sources.yaml` (`unverändert`, `geändert`, `neu`, `unklar`); `null` ohne Eintrag. */
    fun status(
        sources: JsonNode?,
        source: String,
    ): String? = text(entry(sources, source), "status")

    /** `newVersion` der Quelle, nur wenn sie in eine Datei geschrieben werden darf; `null` ohne Wert, Fehler bei unzulässigen Zeichen. */
    fun newVersion(
        sources: JsonNode?,
        source: String,
    ): String? =
        text(entry(sources, source), "newVersion")?.also {
            require(VERSION.matches(it)) { "sources.yaml: newVersion von $source hat unzulässige Zeichen" }
        }

    /** Inhalt von [file] im Lauf [dir], `null` ohne Datei. */
    fun read(file: Path): JsonNode? = if (Files.exists(file)) RunFiles.yaml.readTree(file.toFile()) else null

    /** Steht [source] in `scope.yaml` unter `sources`? Ohne Datei: nein. */
    fun inScope(
        scope: JsonNode?,
        source: String,
    ): Boolean = scope.listAt("sources")?.any { it["id"]?.asText() == source } == true
}
