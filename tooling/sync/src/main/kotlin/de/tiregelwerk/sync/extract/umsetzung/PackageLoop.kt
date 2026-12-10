package de.tiregelwerk.sync.extract.umsetzung

import com.fasterxml.jackson.databind.JsonNode
import de.tiregelwerk.sync.extract.pruefung.Coverage
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.listAt
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import de.tiregelwerk.sync.verify.umsetzung.Locate
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Zahlen eines abgeschlossenen oder zusammengeführten Laufs. */
data class CollectResult(
    val candidates: Int,
    val packages: Int,
)

/**
 * Paket-Schleife: `extract` und `verify` laufen je Paket nacheinander, die Agents schreiben weiter die Dateien auf Laufebene.
 * `package-close` legt sie unter `pakete/<n>/` ab, `package-collect` führt alle Pakete vor `propose` zusammen.
 * Der Fortschritt ist das Dateisystem: Ein Paket ist abgeschlossen, wenn `pakete/<n>/` existiert.
 */
object PackageLoop {
    const val DIR = "pakete"

    /** Arbeitsdateien eines Pakets auf Laufebene. */
    private val FILES =
        listOf("candidates.yaml", "coverage.yaml", "coverage-result.yaml", "located.yaml", "verify-input.yaml", "verified.yaml")

    private val ID = Regex("K-(\\d+)")

    /** Nummern aller Pakete aus `packages.yaml`. */
    fun numbers(dir: Path): List<Int> =
        Packages.packages(dir).map { requireNotNull(it.str("number")?.toIntOrNull()) { "${Packages.FILE}: number fehlt" } }

    fun closed(dir: Path): List<Int> {
        val pakete = dir.resolve(DIR)
        if (!Files.isDirectory(pakete)) return emptyList()
        return Files
            .list(pakete)
            .use { s -> s.map { it.fileName.toString().toIntOrNull() }.toList() }
            .filterNotNull()
            .sorted()
    }

    /** Pakete ohne `pakete/<n>/`; ohne `packages.yaml` (früherer Lauf) gibt es keine. */
    fun open(dir: Path): List<Int> = if (Files.exists(dir.resolve(Packages.FILE))) numbers(dir) - closed(dir).toSet() else emptyList()

    /** Alle Pakete sind abgeschlossen: Die Dateien auf Laufebene sind der zusammengeführte Stand, nicht ein einzelnes Paket. */
    fun merged(dir: Path): Boolean = Files.exists(dir.resolve(Packages.FILE)) && open(dir).isEmpty()

    /** Bereits vergebene Kandidaten-IDs aus den abgeschlossenen Paketen. */
    fun usedIds(dir: Path): Set<String> =
        closed(dir).flatMap { candidates(dir.resolve("$DIR/$it/candidates.yaml")) }.map { it.str("id").orEmpty() }.toSet()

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

    fun status(dir: Path): String {
        require(Files.exists(dir.resolve(Packages.FILE))) { "${Packages.FILE} fehlt (agent-input zuerst)" }
        val all = numbers(dir)
        val open = open(dir)
        return "Pakete: ${all.size}, abgeschlossen: ${(all - open.toSet()).joinToString().ifEmpty { "keine" }}, " +
            "offen: ${open.joinToString().ifEmpty { "keine" }}, nächste Kandidaten-ID: ${nextId(dir)}"
    }

    /** Legt die Dateien des Pakets [paket] unter `pakete/<n>/` ab; liefert die Zahl seiner Kandidaten. */
    fun close(
        root: Path,
        runId: String,
        paket: Int,
    ): Int {
        val dir = RunFiles.runDir(root, runId)
        require(Files.exists(dir.resolve(Packages.FILE))) { "${Packages.FILE} fehlt (agent-input zuerst)" }
        require(paket in numbers(dir)) { "Paket $paket gibt es nicht" }
        require(Packages.current(dir) == paket) { "${Packages.INPUT} gehört zu Paket ${Packages.current(dir)}, nicht zu Paket $paket" }
        val target = dir.resolve("$DIR/$paket")
        require(!Files.exists(target)) { "Paket $paket ist schon abgeschlossen" }
        listOf(
            "candidates.yaml",
            "coverage.yaml",
        ).forEach { require(Files.exists(dir.resolve(it))) { "$it fehlt in $dir (extract zuerst)" } }
        val count = Locate.readCandidates(dir.resolve("candidates.yaml")).size
        if (count >
            0
        ) {
            listOf(
                "located.yaml",
                "verified.yaml",
            ).forEach { require(Files.exists(dir.resolve(it))) { "$it fehlt in $dir (verify zuerst)" } }
        }
        Files.createDirectories(target)
        FILES
            .filter {
                Files.exists(
                    dir.resolve(it),
                )
            }.forEach { Files.move(dir.resolve(it), target.resolve(it), StandardCopyOption.ATOMIC_MOVE) }
        return count
    }

    /** Verwirft die Dateien eines unfertigen Pakets auf Laufebene; liefert die entfernten Namen. */
    fun reset(
        root: Path,
        runId: String,
    ): List<String> {
        val dir = RunFiles.runDir(root, runId)
        return FILES.filter { Files.deleteIfExists(dir.resolve(it)) }
    }

    /** Führt alle abgeschlossenen Pakete zu den Dateien auf Laufebene zusammen und prüft die Abdeckung neu. */
    fun collect(
        root: Path,
        runId: String,
    ): CollectResult {
        val dir = RunFiles.runDir(root, runId)
        require(Files.exists(dir.resolve(Packages.FILE))) { "${Packages.FILE} fehlt (agent-input zuerst)" }
        val open = open(dir)
        require(open.isEmpty()) { "Pakete offen: ${open.joinToString()} (extract, verify, package-close)" }
        val parts = closed(dir).map { dir.resolve("$DIR/$it") }
        val candidates = parts.flatMap { candidates(it.resolve("candidates.yaml")) }
        val ids = candidates.map { it.str("id").orEmpty() }
        require(ids.size == ids.toSet().size) { "candidates.yaml: Kandidaten-IDs über die Pakete nicht eindeutig" }
        RunFiles.writeYaml(dir.resolve("candidates.yaml"), candidates)
        RunFiles.writeYaml(dir.resolve("verified.yaml"), parts.flatMap { items(it.resolve("verified.yaml"), "verified") })
        RunFiles.writeYaml(dir.resolve("located.yaml"), mapOf("results" to parts.flatMap { items(it.resolve("located.yaml"), "results") }))
        val coverage = parts.map { RunFiles.yaml.readTree(it.resolve("coverage.yaml").toFile()) }
        RunFiles.writeYaml(
            dir.resolve("coverage.yaml"),
            listOf("read", "rejected", "rejectedText").associateWith { key -> coverage.flatMap { it.list(key) } },
        )
        val result = Coverage.run(root, runId)
        require(result.violations.isEmpty()) { result.violations.joinToString("\n") }
        return CollectResult(candidates.size, parts.size)
    }

    private fun candidates(file: Path): List<JsonNode> = items(file, "candidates")

    private fun items(
        file: Path,
        key: String,
    ): List<JsonNode> =
        if (Files.exists(file)) {
            RunFiles
                .reading(file.fileName.toString()) {
                    RunFiles.yaml.readTree(file.toFile()).listAt(key)
                }.orEmpty()
        } else {
            emptyList()
        }
}
