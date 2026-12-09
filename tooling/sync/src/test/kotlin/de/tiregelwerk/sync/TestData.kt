package de.tiregelwerk.sync

import java.nio.file.Path

/** Kopiert den kleinen Beispiel-Datenbestand des Moduls `model` nach `<root>/data`. */
internal fun copyFixtureData(root: Path) {
    Path
        .of("../model/src/test/resources/fixtures/data")
        .toAbsolutePath()
        .normalize()
        .toFile()
        .copyRecursively(root.resolve("data").toFile(), overwrite = true)
}
