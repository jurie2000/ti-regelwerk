package de.tiregelwerk.sync.triage.pruefung

import de.tiregelwerk.sync.gemeinsam.pruefung.CheckTestBase
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TriageCheckTest : CheckTestBase() {
    @Test
    fun `triage braucht Modus oder Frage, selection braucht url`() {
        write("triage.yaml", "mode: beides\nids: F-1\n")
        write("selection.yaml", "selected:\n  - {reason: x}\n")
        val p = problems("triage")
        listOf("mode muss", "ids muss eine Liste", "selection.yaml: Eintrag 1: url").forEach { assertTrue(it in p, p) }
        write("triage.yaml", "question: Welcher Modus?\n")
        write("selection.yaml", "selected: []\n")
        assertEquals("", problems("triage"))
    }
}
