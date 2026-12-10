package de.tiregelwerk.sync.pr.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.extract.pruefung.CoverageReport
import de.tiregelwerk.sync.extract.umsetzung.PackageState
import de.tiregelwerk.sync.extract.umsetzung.Packages
import de.tiregelwerk.sync.gemeinsam.umsetzung.Markdown
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import java.nio.file.Files
import java.nio.file.Path

/** Abschnitt „Arbeitspakete“ des Prüfberichts aus `packages.yaml` und `extract-input.yaml`. */
internal object PackagesReport {
    /** `null`, wenn der Lauf keine Pakete hat (früher Lauf oder kein `agent-input`). */
    fun part(dir: Path): CoverageReport.Part? {
        val looped = Files.isDirectory(dir.resolve(PackageState.DIR))
        // Im Schleifenlauf zeigt `extract-input.yaml` nur auf das zuletzt bearbeitete Paket; maßgeblich ist `pakete/`.
        val current = if (looped) null else Packages.current(dir) ?: return null
        val packages = Packages.packages(dir)
        val numbers = packages.map { it.str("number")?.toIntOrNull() }
        require(current == null || current in numbers) { "${Packages.INPUT}: ${Packages.KEY_PACKAGE} steht nicht in ${Packages.FILE}" }
        val handled = if (current == null) PackageState.closed(dir) else listOf(current)
        val otherPackages = packages.filterIndexed { i, _ -> numbers[i] !in handled }
        val progress = if (looped) "${handled.size} von ${packages.size} Paketen bearbeitet." else "Paket $current von ${packages.size}."
        val md = StringBuilder("### Arbeitspakete\n\n$progress\n")
        otherPackages.forEach { p -> md.append("- offen: Paket ${p.str("number")?.toIntOrNull() ?: "?"}: ${sections(p)}\n") }
        Packages.skipped(dir).forEach { (source, number, reason) ->
            md.append("- übersprungen: ${Markdown.inline("$source $number")} ($reason)\n")
        }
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
            .joinToString("; ") { (source, numbers) -> Markdown.inline("$source ${numbers.joinToString(", ")}") }
            .ifEmpty { "(keine Vorauswahl)" }
}
