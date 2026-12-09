package de.tiregelwerk.sync.ablauf.pruefung

import de.tiregelwerk.sync.copyFixtureData
import de.tiregelwerk.sync.gemeinsam.umsetzung.RunStateStore
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/** Gemeinsamer Lauf `r1` mit gültigen Ausgaben aller geprüften Schritte. */
abstract class CheckTestBase {
    @TempDir
    lateinit var root: Path

    protected lateinit var rd: Path

    protected fun candidate(
        id: String,
        statement: String = "Ein Terminal tut alpha.",
        section: String = "\"1.1\"",
    ) = "- {id: $id, source: gemSpec_KT, section: $section, quote: alpha, statement: \"$statement\"}\n"

    /** Setzt den Auftrag des Laufs `r1` in `state.json` neu. */
    protected fun auftrag(text: String) {
        rd.resolve("state.json").toFile().delete()
        RunStateStore(root).update("r1", "triage", "running", auftrag = text)
    }

    protected fun write(
        name: String,
        text: String,
    ) = rd.resolve(name).writeText(text)

    protected fun problems(step: String) = RunCheck.problems(root, "r1", CheckStep.of(step)).joinToString("\n")

    @BeforeEach
    fun setup() {
        rd = root.resolve("runs/r1").also { it.createDirectories() }
        root.resolve("rules").createDirectories()
        root.resolve("rules/vocabulary.yaml").writeText(
            "terms:\n  - {term: eHealth-Kartenterminal, aliasOnly: [KT]}\nforbiddenKeywords: [MUSS]\n",
        )
        write("candidates.yaml", candidate("K-1"))
        write("coverage.yaml", "read:\n  - {source: gemSpec_KT, section: \"1.1\"}\nrejected: []\n")
        write("verified.yaml", "- {candidate: K-1, verdict: belegt, reason: Steht da.}\n")
        write("triage.yaml", "mode: neu\narea: Test\nkeywords: [a, b, c]\n")
        auftrag("neu Kartenterminal")
        copyFixtureData(root)
    }
}
