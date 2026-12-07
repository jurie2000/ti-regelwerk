package de.tiregelwerk.sync

import org.junit.jupiter.api.Assumptions.assumeTrue
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.assertTrue

fun assumePython() =
    assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor() == 0 }.getOrDefault(false), "python3 fehlt")

/** Ruft den Guard wie `.claude/settings.json` auf (`--nach-agent`); liefert Exit-Code und stderr. */
fun guardByAgent(
    guard: Path,
    payload: String,
    env: Map<String, String>,
): Pair<Int, String> {
    val p = ProcessBuilder("python3", guard.toString(), "--nach-agent").also { it.environment().putAll(env) }.start()
    p.outputStream.use { it.write(payload.toByteArray()) }
    assertTrue(p.waitFor(20, TimeUnit.SECONDS))
    return p.exitValue() to p.errorStream.readAllBytes().decodeToString()
}
