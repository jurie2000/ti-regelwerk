package de.tiregelwerk.sync.extract.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.listAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import java.nio.file.Files
import java.nio.file.Path

/**
 * Fortschritt der Paket-Schleife, gelesen aus dem Dateisystem: Ein Paket ist abgeschlossen, wenn `pakete/<n>/` existiert
 * (`package-close`), die Schleife ist fertig, wenn `package-collect` `pakete/collected.yaml` geschrieben hat. Maßgeblich ist
 * `pakete/`, nicht der Schrittstatus in `state.json`. Nur lesend, damit Prüfungen darauf zugreifen können.
 */
object PackageState {
    const val DIR = "pakete"

    /** Marke von `package-collect`: Die Dateien auf Laufebene sind der zusammengeführte Stand. */
    const val COLLECTED = "collected.yaml"

    private val ID = Regex("K-(\\d+)")

    /** Nummern aller Pakete aus `packages.yaml`. */
    fun numbers(dir: Path): List<Int> =
        Packages.packages(dir).map { requireNotNull(it.str("number")?.toIntOrNull()) { "${Packages.FILE}: number fehlt" } }

    /** Ordner `pakete/<n>/` mit einer Zahl ohne führende Null; Dateien, `.tmp` und fremde Namen zählen nicht. */
    fun closed(dir: Path): List<Int> {
        val pakete = dir.resolve(DIR)
        if (!Files.isDirectory(pakete)) return emptyList()
        val names = Files.list(pakete).use { s -> s.filter { Files.isDirectory(it) }.map { it.fileName.toString() }.toList() }
        return names.mapNotNull { n -> n.toIntOrNull()?.takeIf { it.toString() == n } }.sorted()
    }

    /** Pakete ohne `pakete/<n>/`; ohne `packages.yaml` (früherer Lauf) gibt es keine. */
    fun open(dir: Path): List<Int> = if (Files.exists(dir.resolve(Packages.FILE))) numbers(dir) - closed(dir).toSet() else emptyList()

    /** Alle Pakete sind abgeschlossen: Die Dateien auf Laufebene sind kein einzelnes Paket mehr. */
    fun merged(dir: Path): Boolean = Files.exists(dir.resolve(Packages.FILE)) && open(dir).isEmpty()

    fun collected(dir: Path): Boolean = Files.exists(dir.resolve("$DIR/$COLLECTED"))

    /** Schleifenlauf (`pakete/` existiert): `propose` braucht alle Pakete abgeschlossen und zusammengeführt. Frühere Läufe ohne `pakete/` bleiben unberührt. */
    fun requireComplete(dir: Path) {
        if (!Files.isDirectory(dir.resolve(DIR))) return
        val open = open(dir)
        require(open.isEmpty()) { "Pakete offen: ${open.joinToString()} (extract, verify, package-close, package-collect)" }
        require(collected(dir)) { "Pakete nicht zusammengeführt (package-collect)" }
    }

    /** Bereits vergebene Kandidaten-IDs aus den abgeschlossenen Paketen. */
    fun usedIds(dir: Path): Set<String> =
        closed(dir).flatMap { items(dir.resolve("$DIR/$it/candidates.yaml"), "candidates") }.map { it.str("id").orEmpty() }.toSet()

    /** Erste freie Kandidaten-ID, damit die IDs über alle Pakete eindeutig bleiben. */
    fun nextId(dir: Path): String {
        val max =
            usedIds(dir)
                .mapNotNull {
                    ID
                        .matchEntire(it)
                        ?.groupValues
                        ?.get(1)
                        ?.toIntOrNull()
                }.maxOrNull() ?: 0
        return "K-%03d".format(max + 1)
    }

    /** Liste als ganze Datei oder unter [key]; leer, wenn die Datei fehlt. */
    internal fun items(
        file: Path,
        key: String,
    ): List<JsonNode> =
        if (Files.exists(file)) {
            RunFiles.reading(file.fileName.toString()) { RunFiles.yaml.readTree(file.toFile()).listAt(key) }.orEmpty()
        } else {
            emptyList()
        }
}
