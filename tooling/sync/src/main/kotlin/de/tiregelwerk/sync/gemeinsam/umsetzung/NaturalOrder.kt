package de.tiregelwerk.sync.gemeinsam.umsetzung

/**
 * Natürliche Ordnung für IDs aus LLM-Ausgaben: Ziffernfolgen zählen als Zahl, also K-2 vor K-10 und 4.2 vor 4.10.
 * Bei gleichem Zahlwert (K-3, K-03) entscheidet der Text, damit die Ordnung vollständig ist und nicht von der
 * Eingabe-Reihenfolge abhängt (Issue #41). Nur ASCII-Ziffern zählen als Zahl.
 */
internal object NaturalOrder : Comparator<String> {
    private val CHUNK = Regex("[0-9]+|[^0-9]+")

    override fun compare(
        a: String,
        b: String,
    ): Int {
        val chunksA = CHUNK.findAll(a).map { it.value }.toList()
        val chunksB = CHUNK.findAll(b).map { it.value }.toList()
        val byChunk =
            chunksA.zip(chunksB).map { (left, right) ->
                if (left[0] in '0'..'9' &&
                    right[0] in '0'..'9'
                ) {
                    left.toBigInteger().compareTo(right.toBigInteger())
                } else {
                    left.compareTo(right)
                }
            }
        return byChunk.firstOrNull { it != 0 } ?: chunksA.size.compareTo(chunksB.size).takeIf { it != 0 } ?: a.compareTo(b)
    }
}
