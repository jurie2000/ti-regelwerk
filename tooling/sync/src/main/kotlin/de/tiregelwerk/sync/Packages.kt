package de.tiregelwerk.sync

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.RunFiles.list
import de.tiregelwerk.sync.RunFiles.str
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

    /** Mindestens ein Paket, auch ohne Vorauswahl (dann leer: der `extractor` wählt selbst). */
    fun <T> of(sections: List<T>): List<List<T>> = sections.chunked(MAX_SECTIONS).ifEmpty { listOf(emptyList()) }

    fun plan(
        packages: List<List<SectionInput>>,
        keywords: List<String>,
    ) = mapOf(
        "keywords" to keywords,
        "packages" to packages.mapIndexed { i, p -> WorkPackage(i + 1, p.map { PackageSection(it.source, it.section) }) },
    )
}

/** Abschnitt „Arbeitspakete“ des Prüfberichts aus `packages.yaml` und `extract-input.yaml`. */
internal object PackagesReport {
    /** `null`, wenn der Lauf keine Pakete hat (früher Lauf oder kein `agent-input`). */
    fun part(dir: Path): CoverageReport.Part? {
        val plan = dir.resolve(Packages.FILE)
        val input = dir.resolve("extract-input.yaml")
        if (!Files.exists(plan) || !Files.exists(input)) return null
        val current =
            RunFiles.yaml
                .readTree(input.toFile())
                .str("package")
                ?.toIntOrNull() ?: return null
        val packages = RunFiles.yaml.readTree(plan.toFile()).list("packages")
        val open = packages.filter { it.str("number")?.toIntOrNull() != current }
        val md = StringBuilder("### Arbeitspakete\n\nPaket $current von ${packages.size}.\n")
        open.forEach { p -> md.append("- offen: Paket ${p.str("number")}: ${sections(p)}\n") }
        val checks =
            if (open.isEmpty()) {
                emptyList()
            } else {
                listOf("Arbeitspakete: ${open.size} weitere offen (Folgelauf mit demselben Auftrag und --paket <n>)")
            }
        return CoverageReport.Part(md.append("\n").toString(), checks)
    }

    /** `quelle 1.2, 1.3; quelle2 4` je Paket, Werte bereinigt wie in Tabellenzellen. */
    private fun sections(p: JsonNode) =
        p
            .list("sections")
            .groupBy({ it.str("source").orEmpty() }, { it.str("section").orEmpty() })
            .entries
            .joinToString("; ") { (source, numbers) -> ReportInput.cell("$source ${numbers.joinToString(", ")}") }
}
