package de.tiregelwerk.sync.extract.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import java.nio.file.Files
import java.nio.file.Path

/** Ein Abschnitt in `packages.yaml`. */
data class PackageSection(
    val source: String,
    val section: String,
)

/** Ein Arbeitspaket in `packages.yaml`: Nummer ab 1 und seine Abschnitte in Dokumentreihenfolge. */
data class WorkPackage(
    val number: Int,
    val sections: List<PackageSection>,
)

/** Abschnitt in `extract-input.yaml`, dessen Titel oder Anforderungstitel ein Stichwort aus `auftrag.yaml` enthält. */
data class SectionInput(
    val source: String,
    val section: String,
    val file: String,
    val title: String,
    val requirements: Int,
)

/**
 * Arbeitspakete (Issue #81): Die passenden Abschnitte aller Quellen werden der Reihe nach in Pakete zu höchstens
 * [MAX_SECTIONS] geteilt. Ein Lauf bearbeitet ein Paket; die übrigen bleiben für Folgeläufe mit `--paket <n>`.
 * Gleiche Stichworte und Quellversionen ergeben dieselben Pakete.
 */
object Packages {
    /** Höchstzahl gelesener Abschnitte je Paket und damit je Lauf. */
    const val MAX_SECTIONS = 15

    const val FILE = "packages.yaml"

    /** Auftrag des `extractor` mit dem Paket dieses Laufs (`agent-input`). */
    const val INPUT = "extract-input.yaml"
    const val KEY_PACKAGE = "package"
    const val KEY_PACKAGES = "packages"

    /** Paket dieses Laufs; `null`, wenn `packages.yaml` oder `extract-input.yaml` fehlt (früher Lauf). */
    fun current(dir: Path): Int? {
        if (!Files.exists(dir.resolve(FILE)) || !Files.exists(dir.resolve(INPUT))) return null
        val value =
            RunFiles.yaml
                .readTree(dir.resolve(INPUT).toFile())
                .str(KEY_PACKAGE)
                ?.toIntOrNull()
        return requireNotNull(value) { "$INPUT: $KEY_PACKAGE fehlt oder ist keine Zahl" }
    }

    fun packages(dir: Path): List<JsonNode> = RunFiles.yaml.readTree(dir.resolve(FILE).toFile()).list(KEY_PACKAGES)

    /** Mindestens ein Paket, auch ohne Vorauswahl (dann leer: der `extractor` wählt selbst). */
    fun <T> of(sections: List<T>): List<List<T>> = sections.chunked(MAX_SECTIONS).ifEmpty { listOf(emptyList()) }

    fun plan(
        packages: List<List<SectionInput>>,
        keywords: List<String>,
    ) = mapOf(
        "keywords" to keywords,
        KEY_PACKAGES to packages.mapIndexed { i, p -> WorkPackage(i + 1, p.map { PackageSection(it.source, it.section) }) },
    )
}
