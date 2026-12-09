package de.tiregelwerk.sync.gemeinsam.umsetzung

/** Modi eines Laufs (`auftrag.yaml`). */
internal val MODES = setOf("neu", "spec", "korrektur")

/** Urteile des `gegenpruefer` (`verified.yaml`). */
internal object Verdicts {
    /** Urteile, deren Aussage übernommen wird. */
    val KEPT = setOf("belegt", "teilweise")
    val ALL = KEPT + setOf("nicht_belegt", "widersprüchlich", "nicht_auffindbar")

    /** Übernommene Aussage: bei `teilweise` der Vorschlag, sonst die des Kandidaten. */
    fun adoptedStatement(
        verdict: String?,
        candidate: String?,
        suggested: String?,
    ): String? = suggested.takeIf { verdict == "teilweise" } ?: candidate
}
