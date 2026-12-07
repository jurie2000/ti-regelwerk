package de.tiregelwerk.sync.extract.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.extract.pruefung.CoverageReport
import de.tiregelwerk.sync.extract.pruefung.extract
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import de.tiregelwerk.sync.gemeinsam.umsetzung.SectionInput
import de.tiregelwerk.sync.pr.umsetzung.ReportInput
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

/** Abschnitt „Arbeitspakete“ des Prüfberichts aus `packages.yaml` und `extract-input.yaml`. */
internal object PackagesReport {
    /** `null`, wenn der Lauf keine Pakete hat (früher Lauf oder kein `agent-input`). */
    fun part(dir: Path): CoverageReport.Part? {
        val current = Packages.current(dir) ?: return null
        val packages = Packages.packages(dir)
        val numbers = packages.map { it.str("number")?.toIntOrNull() }
        require(current in numbers) { "${Packages.INPUT}: ${Packages.KEY_PACKAGE} steht nicht in ${Packages.FILE}" }
        val otherPackages = packages.filterIndexed { i, _ -> numbers[i] != current }
        val md = StringBuilder("### Arbeitspakete\n\nPaket $current von ${packages.size}.\n")
        otherPackages.forEach { p -> md.append("- offen: Paket ${p.str("number")?.toIntOrNull() ?: "?"}: ${sections(p)}\n") }
        val checks =
            if (otherPackages.isEmpty()) {
                emptyList()
            } else {
                listOf("Arbeitspakete: ${otherPackages.size} weitere offen (Folgelauf mit demselben Auftrag und --paket <n>)")
            }
        return CoverageReport.Part(md.append("\n").toString(), checks)
    }

    /** `quelle 1.2, 1.3; quelle2 4` je Paket; Werte stammen aus Dokumenten und gehen in den PR-Text, darum `inline`. */
    private fun sections(p: JsonNode) =
        p
            .list("sections")
            .groupBy({ it.str("source").orEmpty() }, { it.str("section").orEmpty() })
            .entries
            .joinToString("; ") { (source, numbers) -> ReportInput.inline("$source ${numbers.joinToString(", ")}") }
            .ifEmpty { "(keine Vorauswahl)" }
}
