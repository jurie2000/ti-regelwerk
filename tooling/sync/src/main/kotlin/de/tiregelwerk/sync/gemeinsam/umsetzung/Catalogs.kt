package de.tiregelwerk.sync.gemeinsam.umsetzung

import de.tiregelwerk.model.Catalog
import de.tiregelwerk.model.CatalogLoader
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path

/** `data/` des Repos und was sich aus ihm ableiten lässt. */
object Catalogs {
    /** `data/` unter [root]. Fehlt das Verzeichnis, ist das ein Fehler und kein leerer Katalog. */
    fun load(root: Path): Catalog {
        val dir = root.resolve("data")
        if (!Files.isDirectory(dir)) throw NoSuchFileException(dir.toString())
        return CatalogLoader.loadTree(dir)
    }

    /** Alle Kennungen in [catalog]: Quellen, Fakten und Modell-Einträge. */
    fun knownIds(catalog: Catalog): Set<String> =
        catalog.sources.map { it.id }.toSet() + catalog.facts.map { it.id } + catalog.modelEntries.map { it.id }
}
