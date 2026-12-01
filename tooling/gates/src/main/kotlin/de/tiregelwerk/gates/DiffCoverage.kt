package de.tiregelwerk.gates

import org.w3c.dom.Element
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Gate „Testabdeckung des geänderten Codes“ (docs/002-review.md, 3.1): Anteil der geänderten, ausführbaren Zeilen in
 * `src/main/kotlin`, die Tests ausführen. Geändert = `git diff <merge-base>`, ausführbar und abgedeckt = Kover-XML (JaCoCo-Format).
 * Zeilen ohne Bytecode (Kommentare, Importe, Leerzeilen) stehen nicht im Bericht und zählen nicht.
 */
object DiffCoverage {
    data class Result(
        val covered: Int,
        val missed: Map<String, List<Int>>,
    ) {
        val total get() = covered + missed.values.sumOf { it.size }
        val percent get() = if (total == 0) 100.0 else covered * 100.0 / total
    }

    private const val MAIN = "/src/main/kotlin/"
    private val hunk = Regex("""^@@ -\S+ \+(\d+)(?:,(\d+))? @@""")

    fun run(
        args: List<String>,
        out: PrintStream,
        repo: Path = Path.of("."),
    ): Int {
        val min = option(args, "--min", "80").toDouble()
        val report = Path.of(option(args, "--report", "build/reports/kover/report.xml"))
        if (!Files.exists(report)) {
            out.println("Kover-Bericht fehlt: $report (vorher ./gradlew koverXmlReport)")
            return 1
        }
        val base = option(args, "--base", "origin/main")
        val diff = git(repo, "diff", "-U0", "--no-color", git(repo, "merge-base", base, "HEAD").trim(), "--", "*.kt")
        val result = evaluate(changedLines(diff), lineCoverage(report))
        out.println(
            "Abdeckung geänderter Code: ${result.covered}/${result.total} Zeilen (${"%.1f".format(
                Locale.ROOT,
                result.percent,
            )} %), Grenze $min %",
        )
        result.missed.forEach { (file, lines) -> out.println("  nicht abgedeckt: $file Zeilen ${lines.joinToString()}") }
        return if (result.percent + 1e-9 >= min) 0 else 1
    }

    /** Geänderte Zeilen je Datei unter `src/main/kotlin` aus einem `git diff -U0`. */
    fun changedLines(diff: String): Map<String, Set<Int>> {
        val out = mutableMapOf<String, MutableSet<Int>>()
        var file: String? = null
        diff.lineSequence().forEach { line ->
            when {
                line.startsWith("+++ ") ->
                    file =
                        line.removePrefix("+++ ").removePrefix("b/").takeIf { MAIN in "/$it" && it.endsWith(".kt") }
                line.startsWith("@@") && file != null -> {
                    val m = hunk.find(line) ?: return@forEach
                    val start = m.groupValues[1].toInt()
                    val count = m.groupValues[2].ifEmpty { "1" }.toInt()
                    out.getOrPut(file!!) { mutableSetOf() } += start until start + count
                }
            }
        }
        return out
    }

    /** Je Quelldatei (`<paket>/<Datei>.kt`) die ausführbaren Zeilen und ob Tests sie ausführen. */
    fun lineCoverage(report: Path): Map<String, Map<Int, Boolean>> {
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        val doc = factory.newDocumentBuilder().parse(report.toFile())
        val out = mutableMapOf<String, MutableMap<Int, Boolean>>()
        val packages = doc.getElementsByTagName("package")
        for (p in 0 until packages.length) {
            val pkg = packages.item(p) as Element
            val files = pkg.getElementsByTagName("sourcefile")
            for (f in 0 until files.length) {
                val file = files.item(f) as Element
                val lines = out.getOrPut("${pkg.getAttribute("name")}/${file.getAttribute("name")}") { mutableMapOf() }
                val nodes = file.getElementsByTagName("line")
                for (l in 0 until nodes.length) {
                    val line = nodes.item(l) as Element
                    val nr = line.getAttribute("nr").toInt()
                    lines[nr] = (lines[nr] ?: false) || line.getAttribute("ci").toInt() > 0
                }
            }
        }
        return out
    }

    fun evaluate(
        changed: Map<String, Set<Int>>,
        coverage: Map<String, Map<Int, Boolean>>,
    ): Result {
        var covered = 0
        val missed = sortedMapOf<String, List<Int>>()
        changed.forEach { (path, lines) ->
            val lineMap = coverage[path.substringAfter(MAIN.drop(1))] ?: emptyMap()
            val executable = lines.filter { it in lineMap }.sorted()
            covered += executable.count { lineMap.getValue(it) }
            executable.filterNot { lineMap.getValue(it) }.takeIf { it.isNotEmpty() }?.let { missed[path] = it }
        }
        return Result(covered, missed)
    }

    private fun git(
        repo: Path,
        vararg args: String,
    ): String {
        val p = ProcessBuilder(listOf("git") + args).directory(repo.toFile()).redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        check(p.waitFor(60, TimeUnit.SECONDS) && p.exitValue() == 0) { "git ${args.joinToString(" ")} fehlgeschlagen: $text" }
        return text
    }
}
