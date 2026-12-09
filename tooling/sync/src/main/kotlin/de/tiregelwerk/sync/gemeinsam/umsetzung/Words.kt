package de.tiregelwerk.sync.gemeinsam.umsetzung

/** Wörter eines Auftrags oder Satzes. */
object Words {
    private val WORD = Regex("[A-Za-z0-9_.-]+")

    /** Buchstaben, Ziffern, `_`, `.` und `-` bilden ein Wort, alles andere trennt. Punkte und Striche am Rand entfallen. */
    fun split(text: String): List<String> =
        WORD
            .findAll(text)
            .map { it.value.trim('.', '-') }
            .filter { it.isNotEmpty() }
            .toList()
}
