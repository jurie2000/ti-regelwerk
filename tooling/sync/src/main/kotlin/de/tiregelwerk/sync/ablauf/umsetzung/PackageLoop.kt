package de.tiregelwerk.sync.ablauf.umsetzung

import de.tiregelwerk.sync.extract.pruefung.Coverage
import de.tiregelwerk.sync.extract.umsetzung.PackageState
import de.tiregelwerk.sync.extract.umsetzung.Packages
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.list
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles.str
import de.tiregelwerk.sync.verify.umsetzung.Locate
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Ergebnis von `package-collect`. */
data class CollectResult(
    val candidates: Int,
    val packages: Int,
)

/**
 * Paket-Schleife: `extract` und `verify` laufen je Paket nacheinander, die Agents schreiben weiter die Dateien auf Laufebene.
 * `package-close` legt sie unter `pakete/<n>/` ab, `package-collect` führt alle Pakete vor `propose` zusammen.
 * Den Fortschritt liest [PackageState].
 */
object PackageLoop {
    /** Ergebnisse eines Pakets, die `package-collect` zusammenführt, und Eingaben, die `agent-input` je Paket neu erzeugt. */
    private val FILES =
        listOf("candidates.yaml", "coverage.yaml", "coverage-result.yaml", "located.yaml", "verified.yaml", "verify-input.yaml")

    fun status(dir: Path): String {
        require(Files.exists(dir.resolve(Packages.FILE))) { "${Packages.FILE} fehlt (agent-input zuerst)" }
        val all = PackageState.numbers(dir)
        val open = PackageState.open(dir)
        return "Pakete: ${all.size}, abgeschlossen: ${(all - open.toSet()).joinToString().ifEmpty { "keine" }}, " +
            "offen: ${open.joinToString().ifEmpty { "keine" }}, nächste Kandidaten-ID: ${PackageState.nextId(dir)}"
    }

    /** Legt die Dateien des Pakets [paket] unter `pakete/<n>/` ab (erst in einen `.tmp`-Ordner, dann umbenannt); liefert die Zahl seiner Kandidaten. */
    fun close(
        root: Path,
        runId: String,
        paket: Int,
    ): Int {
        val dir = RunFiles.runDir(root, runId)
        require(Files.exists(dir.resolve(Packages.FILE))) { "${Packages.FILE} fehlt (agent-input zuerst)" }
        require(paket in PackageState.numbers(dir)) { "Paket $paket gibt es nicht" }
        require(Files.exists(dir.resolve(Packages.INPUT))) { "${Packages.INPUT} fehlt (agent-input zuerst)" }
        require(Packages.current(dir) == paket) { "${Packages.INPUT} gehört zu Paket ${Packages.current(dir)}, nicht zu Paket $paket" }
        val target = dir.resolve("${PackageState.DIR}/$paket")
        require(!Files.exists(target)) { "Paket $paket ist schon abgeschlossen" }
        listOf("candidates.yaml", "coverage.yaml", "coverage-result.yaml").forEach {
            require(Files.exists(dir.resolve(it))) { "$it fehlt in $dir (extract zuerst)" }
        }
        val ids = Locate.readCandidates(dir.resolve("candidates.yaml")).map { it.id }
        if (ids.isNotEmpty()) requireVerified(dir, ids)
        val tmp = dir.resolve("${PackageState.DIR}/.$paket.tmp")
        tmp.toFile().deleteRecursively()
        Files.createDirectories(tmp)
        FILES.filter { Files.exists(dir.resolve(it)) }.forEach { Files.move(dir.resolve(it), tmp.resolve(it)) }
        Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE)
        return ids.size
    }

    private fun requireVerified(
        dir: Path,
        ids: List<String>,
    ) {
        listOf("located.yaml", "verified.yaml").forEach { require(Files.exists(dir.resolve(it))) { "$it fehlt in $dir (verify zuerst)" } }
        val located = PackageState.items(dir.resolve("located.yaml"), "results").map { it.str("candidate") }.toSet()
        val verified = PackageState.items(dir.resolve("verified.yaml"), "verified").map { it.str("candidate") }.toSet()
        val missing = ids.filter { it !in located || it !in verified }
        require(missing.isEmpty()) { "Kandidaten ohne Fundstelle oder Urteil: ${missing.joinToString()} (verify zuerst)" }
    }

    /** Verwirft die Dateien eines unfertigen Pakets auf Laufebene und liegengebliebene `.tmp`-Ordner; liefert die entfernten Namen. */
    fun reset(
        root: Path,
        runId: String,
    ): List<String> {
        val dir = RunFiles.runDir(root, runId)
        require(!PackageState.collected(dir)) { "Pakete sind zusammengeführt: package-reset gilt nur für ein unfertiges Paket" }
        val pakete = dir.resolve(PackageState.DIR)
        val leftovers =
            if (Files.isDirectory(pakete)) {
                Files.list(pakete).use { s -> s.filter { it.fileName.toString().endsWith(".tmp") }.toList() }
            } else {
                emptyList()
            }
        leftovers.forEach { it.toFile().deleteRecursively() }
        return FILES.filter { Files.deleteIfExists(dir.resolve(it)) } + leftovers.map { it.fileName.toString() }
    }

    /** Führt alle abgeschlossenen Pakete zu den Dateien auf Laufebene zusammen, prüft die Abdeckung neu und setzt die Marke für `propose`. */
    fun collect(
        root: Path,
        runId: String,
    ): CollectResult {
        val dir = RunFiles.runDir(root, runId)
        require(Files.exists(dir.resolve(Packages.FILE))) { "${Packages.FILE} fehlt (agent-input zuerst)" }
        val open = PackageState.open(dir)
        require(open.isEmpty()) { "Pakete offen: ${open.joinToString()} (extract, verify, package-close)" }
        Files.deleteIfExists(dir.resolve("${PackageState.DIR}/${PackageState.COLLECTED}"))
        val numbers = PackageState.numbers(dir)
        val parts = numbers.associateWith { dir.resolve("${PackageState.DIR}/$it") }
        parts.forEach { (n, part) ->
            listOf("candidates.yaml", "coverage.yaml").forEach { require(Files.exists(part.resolve(it))) { "Paket $n: $it fehlt" } }
            if (PackageState.items(part.resolve("candidates.yaml"), "candidates").isNotEmpty()) {
                listOf("located.yaml", "verified.yaml").forEach { require(Files.exists(part.resolve(it))) { "Paket $n: $it fehlt" } }
            }
        }
        val candidates = parts.values.flatMap { PackageState.items(it.resolve("candidates.yaml"), "candidates") }
        val ids = candidates.map { it.str("id").orEmpty() }
        require(ids.size == ids.toSet().size) { "candidates.yaml: Kandidaten-IDs über die Pakete nicht eindeutig" }
        RunFiles.writeYaml(dir.resolve("candidates.yaml"), candidates)
        RunFiles.writeYaml(
            dir.resolve("verified.yaml"),
            parts.values.flatMap { PackageState.items(it.resolve("verified.yaml"), "verified") },
        )
        RunFiles.writeYaml(
            dir.resolve("located.yaml"),
            mapOf("results" to parts.values.flatMap { PackageState.items(it.resolve("located.yaml"), "results") }),
        )
        val coverage =
            parts.values.map {
                RunFiles.reading(
                    "coverage.yaml",
                ) { RunFiles.yaml.readTree(it.resolve("coverage.yaml").toFile()) }
            }
        RunFiles.writeYaml(
            dir.resolve("coverage.yaml"),
            listOf("read", "rejected", "rejectedText").associateWith { key -> coverage.flatMap { it.list(key) } },
        )
        val result = Coverage.run(root, runId)
        require(result.violations.isEmpty()) { result.violations.joinToString("\n") }
        RunFiles.writeYaml(dir.resolve("${PackageState.DIR}/${PackageState.COLLECTED}"), mapOf("packages" to numbers))
        return CollectResult(candidates.size, parts.size)
    }
}
