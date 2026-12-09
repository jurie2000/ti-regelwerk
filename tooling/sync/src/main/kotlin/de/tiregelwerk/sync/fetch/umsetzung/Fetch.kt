package de.tiregelwerk.sync.fetch.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.RunFiles
import de.tiregelwerk.sync.scope.umsetzung.Scope
import de.tiregelwerk.sync.scope.umsetzung.ScopeResult
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourceResult
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourcesCheck
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourcesChecker
import java.nio.file.Files
import java.nio.file.Path

/** [sources] ist `null`, genau wenn [nothingAffected] gilt: `scope` fand keine betroffene Quelle, es wurde nichts abgerufen. */
data class FetchResult(
    val scope: ScopeResult,
    val sources: List<SourceResult>?,
) {
    val nothingAffected: Boolean get() = scope.sources.isEmpty()
}

/**
 * `fetch`: bestimmt die betroffenen Quellen (`scope.yaml`) und ruft sie danach ab (`sources.yaml`).
 * Ohne betroffene Quelle gibt es nichts abzurufen. Eine `sources.yaml` aus einem früheren Durchlauf derselben Lauf-ID
 * wird dann entfernt, damit spätere Schritte keinen alten Stand lesen.
 */
object Fetch {
    fun run(
        root: Path,
        runId: String,
        checker: SourcesChecker = SourcesChecker(),
    ): FetchResult {
        val scope = Scope.run(root, runId)
        if (scope.sources.isEmpty()) {
            Files.deleteIfExists(RunFiles.runDir(root, runId).resolve("sources.yaml"))
            return FetchResult(scope, null)
        }
        return FetchResult(scope, SourcesCheck.run(root, runId, checker))
    }
}
