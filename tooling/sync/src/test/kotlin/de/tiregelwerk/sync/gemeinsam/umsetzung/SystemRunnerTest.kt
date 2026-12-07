package de.tiregelwerk.sync.gemeinsam.umsetzung

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path
import java.time.Duration
import kotlin.io.path.readText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SystemRunnerTest {
    @TempDir
    lateinit var dir: Path

    @Test
    fun `git darf nicht auf Eingaben warten`() {
        val out = SystemRunner.run(dir, listOf("sh", "-c", "echo \"\$GIT_TERMINAL_PROMPT|\$GIT_SSH_COMMAND\"")).out.trim()
        val prompt = System.getenv("GIT_TERMINAL_PROMPT") ?: "0"
        val ssh = System.getenv("GIT_SSH_COMMAND") ?: "ssh -o BatchMode=yes"
        assertEquals("$prompt|$ssh", out)
    }

    @Test
    fun `Zeitüberschreitung nennt Dauer und Verzeichnis und beendet Kindprozesse`() {
        val cmd = listOf("sh", "-c", "sleep 30 & echo \$! > pid; wait")
        val message = assertThrows<IOException> { SystemRunner.run(dir, cmd, Duration.ofSeconds(1)) }.message!!
        assertContains(message, "Zeitüberschreitung nach 1000 ms in $dir")
        val child =
            ProcessHandle.of(
                dir
                    .resolve("pid")
                    .readText()
                    .trim()
                    .toLong(),
            )
        child.ifPresent { it.onExit().get(5, java.util.concurrent.TimeUnit.SECONDS) }
        assertFalse(child.map { it.isAlive }.orElse(false))
    }
}
