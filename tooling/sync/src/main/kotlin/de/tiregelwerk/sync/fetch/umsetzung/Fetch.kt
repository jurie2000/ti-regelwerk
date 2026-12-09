package de.tiregelwerk.sync.fetch.umsetzung

import de.tiregelwerk.sync.scope.umsetzung.Scope
import de.tiregelwerk.sync.scope.umsetzung.ScopeResult
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourceResult
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourcesCheck
import de.tiregelwerk.sync.sourcescheck.umsetzung.SourcesChecker
import java.nio.file.Path

/** [sources] ist `null`, wenn `scope` keine betroffene Quelle fand und nichts abgerufen wurde. */
data class FetchResult(
    val scope: ScopeResult,
    val sources: List<SourceResult>?,
)

/**
 * `fetch`: bestimmt die betroffenen Quellen (`scope.yaml`) und ruft sie danach ab (`sources.yaml`).
 * Ohne betroffene Quelle gibt es nichts abzurufen; `sources.yaml` entsteht dann nicht.
 */
object Fetch {
    fun run(
        root: Path,
        runId: String,
        checker: SourcesChecker = SourcesChecker(),
    ): FetchResult {
        val scope = Scope.run(root, runId)
        val sources = if (scope.sources.isEmpty()) null else SourcesCheck.run(root, runId, checker)
        return FetchResult(scope, sources)
    }
}
