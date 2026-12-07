package de.tiregelwerk.sync.gemeinsam.umsetzung

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit

/** Ergebnis eines externen Aufrufs. */
data class ProcResult(
    val exit: Int,
    val out: String,
    val err: String,
)

/** Startet externe Programme (git, gh) ohne Shell. Lässt sich im Test ersetzen. */
fun interface Runner {
    /** Wirft `IOException`, wenn das Programm nicht gestartet werden kann. */
    fun run(
        dir: Path,
        cmd: List<String>,
    ): ProcResult
}

object SystemRunner : Runner {
    private val TIMEOUT = Duration.ofSeconds(120)

    override fun run(
        dir: Path,
        cmd: List<String>,
    ) = run(dir, cmd, TIMEOUT)

    internal fun run(
        dir: Path,
        cmd: List<String>,
        timeout: Duration,
    ): ProcResult {
        val out = Files.createTempFile("sync-out", ".txt")
        val err = Files.createTempFile("sync-err", ".txt")
        try {
            val p =
                ProcessBuilder(cmd)
                    .directory(dir.toFile())
                    .redirectOutput(out.toFile())
                    .redirectError(err.toFile())
                    // Ohne Terminal darf git nicht auf Passwort oder Passphrase warten.
                    .also {
                        it.environment().putIfAbsent("GIT_TERMINAL_PROMPT", "0")
                        it.environment().putIfAbsent("GIT_SSH_COMMAND", "ssh -o BatchMode=yes")
                    }.start()
                    .also { it.outputStream.close() }
            if (!p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                p.descendants().forEach { it.destroyForcibly() }
                p.destroyForcibly()
                throw IOException("Zeitüberschreitung nach ${timeout.toMillis()} ms in $dir: ${cmd.joinToString(" ")}")
            }
            return ProcResult(p.exitValue(), Files.readString(out), Files.readString(err))
        } finally {
            Files.deleteIfExists(out)
            Files.deleteIfExists(err)
        }
    }
}
