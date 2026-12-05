package de.tiregelwerk.validate

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals

class SchemasTest {
    /** Dialekt und Pfadformat stehen nur in Schemas.kt; ein Wechsel der Bibliothek betrifft dann nur diese Datei. */
    @Test
    fun `only Schemas_kt creates the SchemaRegistry`() {
        val users =
            Files.walk(Path.of("src/main/kotlin")).use { files ->
                files.filter { it.name.endsWith(".kt") && "SchemaRegistry" in it.readText() }.map { it.name }.toList()
            }
        assertEquals(listOf("Schemas.kt"), users)
    }
}
