package de.tiregelwerk.sync.review.umsetzung

import com.fasterxml.jackson.databind.json.JsonMapper
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Die fünf Sichten des `pruefer` stehen im Code, im Schema der Befundliste und im Agenten; sie dürfen nicht auseinanderlaufen. */
class ReviewSightsTest {
    private val schema = JsonMapper().readTree(Files.readString(Path.of("../../schema/review.json")))
    private val agent = Files.readString(Path.of("../../.claude/agents/pruefer.md"))

    @Test
    fun `jede Sicht des Codes ist im Schema erlaubt`() {
        val allowed = schema["\$defs"]["sicht"]["enum"].map { it.asText() }.toSet()
        assertTrue(allowed.containsAll(ReviewFiles.ROWS_BY_SIGHT.keys), "${ReviewFiles.ROWS_BY_SIGHT.keys} nicht in $allowed")
    }

    @Test
    fun `pruefer-md nennt dieselben Sichten mit denselben Zeilen`() {
        val section = agent.substringAfter("### Sichten").substringBefore("### Befunde")
        val sights =
            Regex("""\*\*(\w+)\*\*\n((?:\d+\..*\n(?:    .*\n)*)+)""").findAll(section).associate { m ->
                m.groupValues[1] to Regex("""(?m)^(\d+)\.""").findAll(m.groupValues[2]).map { it.groupValues[1].toInt() }.toList()
            }
        assertEquals(ReviewFiles.ROWS_BY_SIGHT.mapValues { it.value.toList() }, sights)
    }

    @Test
    fun `pruefer-md nennt die Vorabprüfung genau bei den Zeilen des Werkzeugs, und sie liegen in der Sicht aenderungsart`() {
        val section = agent.substringAfter("### Sichten").substringBefore("#### Vorabprüfung")
        val rows = Regex("""(?m)^(\d+)\. (.*(?:\n    .*)*)""").findAll(section).associate { it.groupValues[1].toInt() to it.groupValues[2] }
        assertEquals(ReviewFiles.ROWS.toSet(), rows.keys)
        assertEquals(ReviewFiles.MACHINE_ROWS, rows.filterValues { "Vorabprüfung" in it }.keys)
        assertTrue(ReviewFiles.MACHINE_ROWS.all { it in ReviewFiles.ROWS_BY_SIGHT.getValue("aenderungsart") })
    }
}
