package de.tiregelwerk.sync.klaeren.umsetzung

/** Wörter eines Satzes in einheitlicher Schreibweise: klein, Umlaute aufgelöst, nur Buchstaben und Ziffern. */
internal fun tokens(text: String): List<String> =
    text
        .lowercase()
        .replace("ä", "ae")
        .replace("ö", "oe")
        .replace("ü", "ue")
        .replace("ß", "ss")
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()
        .split(' ')
        .filter { it.isNotEmpty() }

/** Zeichen, um die sich zwei Wörter höchstens unterscheiden dürfen, damit [similar] sie als Tippfehler wertet. */
private fun allowedEdits(length: Int) = if (length >= LONG_WORD) 2 else 1

private const val LONG_WORD = 9
private const val MIN_SIMILAR = 6

/** Zwei verschiedene Wörter, die sich in wenigen Zeichen unterscheiden. Kurze Wörter zählen nie als ähnlich. */
internal fun similar(
    a: String,
    b: String,
): Boolean = a != b && a.length >= MIN_SIMILAR && b.length >= MIN_SIMILAR && editDistance(a, b) <= allowedEdits(minOf(a.length, b.length))

internal fun editDistance(
    a: String,
    b: String,
): Int {
    var previous = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val current = IntArray(b.length + 1)
        current[0] = i
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
        }
        previous = current
    }
    return previous[b.length]
}

/** Wörter, die allein nichts über das Thema sagen: Funktionswörter und die Wörter einer Bitte. */
internal val STOPWORDS: Set<String> =
    (
        "der die das den dem des ein eine einer einen einem eines und oder von vom nach zu zum zur zwischen ist sind war waren wird " +
            "werden wurde schon bereits noch auch nur mal bitte nicht kein keine mit bei auf fuer im in an am als wie was wer wo " +
            "ich wir du ihr es sie er dass ob wenn dann also aber so da hier dort aus ueber unter bis ab um " +
            "aufgenommen aufnehmen aufnahme ergaenze ergaenzen ergaenzt information informationen stimmt falsch richtig " +
            "pruefe pruefen schau schauen nochmal anschauen anschaun lass uns bitte gibt gibts haben hat habe man mal nur wie " +
            "verbindung verbindungen verbunden kommuniziert neu spec korrektur"
    ).split(' ').toSet()

/** Wörter, die für einen Fakt zählen: Inhaltswörter ab drei Zeichen (auch Kürzel wie TLS). */
internal fun contentWords(tokens: List<String>): List<String> = tokens.filter { it.length >= MIN_CONTENT && it !in STOPWORDS }.distinct()

private const val MIN_CONTENT = 3
