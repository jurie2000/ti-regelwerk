package de.tiregelwerk.sync.extract.umsetzung

import com.fasterxml.jackson.annotation.JsonInclude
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

/**
 * Abschnitt in `extract-input.yaml`, dessen Titel, Anforderungstitel oder Text ein Stichwort aus `auftrag.yaml` enthält.
 * [anforderungen] nennt im Modus `korrektur` die IDs, die der `extractor` aufnimmt (siehe `Anforderungsfilter`); sonst fehlt das Feld.
 */
data class SectionInput(
    val source: String,
    val section: String,
    val file: String,
    val title: String,
    val requirements: Int,
    val chars: Int = 0,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val anforderungen: List<String>? = null,
)

/**
 * Arbeitspakete (Issue #81): Die passenden Abschnitte aller Quellen werden der Reihe nach in Pakete zu höchstens
 * [MAX_SECTIONS] Abschnitten und [MAX_CHARS] Zeichen geteilt; ein größerer Abschnitt bildet allein ein Paket. Ein Lauf bearbeitet ein Paket; die übrigen bleiben für Folgeläufe mit `--paket <n>`.
 * Gleiche Stichworte und Quellversionen ergeben dieselben Pakete.
 */
object Packages {
    /** Höchstzahl gelesener Abschnitte je Paket und damit je Lauf. */
    const val MAX_SECTIONS = 15

    /** Höchstzahl Zeichen je Paket (etwa 15.000 Tokens Quelltext). */
    const val MAX_CHARS = 60_000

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
    fun <T> of(
        sections: List<T>,
        chars: (T) -> Int = { 0 },
    ): List<List<T>> {
        val packages = mutableListOf<MutableList<T>>()
        var size = 0
        for (s in sections) {
            val c = chars(s)
            val last = packages.lastOrNull()
            if (last == null || last.size >= MAX_SECTIONS || size + c > MAX_CHARS) {
                packages += mutableListOf(s)
                size = c
            } else {
                last += s
                size += c
            }
        }
        return packages.ifEmpty { listOf(emptyList()) }
    }

    /** Abschnitte, die `sections` als Verzeichnis oder Literaturliste übersprungen hat: `Quelle`, Nummer, Grund. */
    fun skipped(dir: Path): List<Triple<String, String, String>> {
        val text = dir.resolve("text")
        if (!Files.isDirectory(text)) return emptyList()
        return Files.list(text).use { it.sorted().toList() }.flatMap { source ->
            val toc = source.resolve("toc.yaml")
            if (!Files.exists(toc)) return@flatMap emptyList()
            RunFiles.yaml.readTree(toc.toFile()).list("sections").mapNotNull { e ->
                e.str("skip")?.let { Triple(source.fileName.toString(), e.str("number").orEmpty(), it) }
            }
        }
    }

    /** Ein bereits geschriebener Plan gilt für alle Folgeläufe: weicht der neue ab (Text, Stichworte, Größe), Fehler statt stiller Verschiebung. */
    fun requireSame(
        dir: Path,
        packages: List<List<SectionInput>>,
    ) {
        if (!Files.exists(dir.resolve(FILE))) return
        val old = packages(dir).map { p -> p.list("sections").map { it.str("source") to it.str("section") } }
        val new = packages.map { p -> p.map { it.source to it.section } }
        require(
            old == new,
        ) { "$FILE weicht von den jetzigen Abschnitten ab (Text, Stichworte oder Paketgröße geändert); Lauf neu beginnen" }
    }

    fun plan(
        packages: List<List<SectionInput>>,
        keywords: List<String>,
    ) = mapOf(
        "keywords" to keywords,
        KEY_PACKAGES to packages.mapIndexed { i, p -> WorkPackage(i + 1, p.map { PackageSection(it.source, it.section) }) },
    )
}
