package de.tiregelwerk.sync

import com.fasterxml.jackson.dataformat.yaml.YAMLMapper
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.assertEquals

/** Schritte und Status im Code und im Playbook dürfen nicht auseinanderlaufen. */
class SyncPlaybookTest {
    private val playbook = YAMLMapper().readTree(Path.of("../../playbooks/spec-sync.yaml").toFile())

    @Test
    fun `STEPS gleich schritte im Playbook`() {
        assertEquals(RunState.STEPS, playbook["schritte"].map { it["id"].asText() })
    }

    @Test
    fun `STATUSES gleich status werte im Playbook`() {
        assertEquals(RunState.STATUSES, playbook["status"]["werte"].map { it.asText() })
    }
}
