package de.tiregelwerk.sync.gemeinsam.umsetzung

/** Git-Refs, die Befehle als Basis eines Diffs oder Gates annehmen (`--base`). */
internal object Refs {
    const val DEFAULT_BASE = "origin/main"

    /** Ein Git-Ref ohne führenden Bindestrich (kein Schalter für `git diff`) und ohne `..` (kein eigener Bereich). */
    private val BASE = Regex("[A-Za-z0-9][A-Za-z0-9._/-]{0,100}")

    fun requireBase(base: String) =
        require(BASE.matches(base) && ".." !in base) { "agent-input: --base ist kein einfacher Git-Ref (ist: ${base.take(40)})" }
}
