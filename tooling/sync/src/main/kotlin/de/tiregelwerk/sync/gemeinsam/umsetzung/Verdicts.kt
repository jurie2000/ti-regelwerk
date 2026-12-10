package de.tiregelwerk.sync.gemeinsam.umsetzung

/** Modi eines Laufs (`auftrag.yaml`). */
internal val MODES = setOf("neu", "spec", "korrektur")

/** Urteile des `gegenpruefer` (`verified.yaml`). */
internal object Verdicts {
    /** Urteile, deren Aussage übernommen wird. */
    val KEPT = setOf("belegt", "teilweise")
    val ALL = KEPT + setOf("nicht_belegt", "widersprüchlich", "nicht_auffindbar")

    /** Erlaubte Werte für `effect` bei Gegenstellen (Skill `verify`). */
    val EFFECTS = listOf("bestätigt", "präzisiert", "schränkt ein", "widerspricht", "abweichende Fassung", "keiner")

    /** Klassen einer Gegenfrage (Skill `verify`). */
    val CLASSES = setOf("beantwortet", "quelle_fehlt", "entscheidung")

    /** Erlaubte Werte für `blocking`, nur bei `entscheidung`. */
    val BLOCKING = setOf("ja", "nein")

    /** Übernommene Aussage: bei `teilweise` der Vorschlag, sonst die des Kandidaten. */
    fun adoptedStatement(
        verdict: String?,
        candidate: String?,
        suggested: String?,
    ): String? = suggested.takeIf { verdict == "teilweise" } ?: candidate
}
