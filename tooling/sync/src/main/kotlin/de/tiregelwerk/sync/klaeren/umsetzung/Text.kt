package de.tiregelwerk.sync.klaeren.umsetzung

import de.tiregelwerk.sync.gemeinsam.umsetzung.MODES
import de.tiregelwerk.validate.DataLint
import kotlin.math.abs

/** Kürzeste Länge eines Wortes für Namensteile, Tippfehler und Stammvergleich. Kürzere Wörter gäben zu viele Zufallstreffer. */
internal const val MIN_WORD = 6

/** Ab dieser Länge sind zwei Tippfehler erlaubt, darunter einer. */
private const val LONG_WORD = 9

/** Inhaltswörter ab dieser Länge zählen für Fakten (auch Kürzel wie TLS). */
private const val MIN_CONTENT = 3

/** Wörter eines Satzes in einheitlicher Schreibweise: klein, Umlaute aufgelöst, nur Buchstaben und Ziffern. */
internal fun tokens(text: String): List<String> = DataLint.kebab(text).split('-').filter { it.isNotEmpty() }

/** Zwei verschiedene Wörter, die sich in wenigen Zeichen unterscheiden. Kurze Wörter zählen nie als ähnlich. */
internal fun similar(
    a: String,
    b: String,
): Boolean {
    val shorter = minOf(a.length, b.length)
    if (a == b || shorter < MIN_WORD) return false
    val allowed = if (shorter >= LONG_WORD) 2 else 1
    return abs(a.length - b.length) <= allowed && editDistance(a, b) <= allowed
}

private fun editDistance(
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

private fun words(text: String) = text.split(' ').toSet()

private val FUNCTION_WORDS =
    words(
        "der die das den dem des ein eine einer einen einem eines und oder von vom nach zu zum zur zwischen ist sind war waren wird " +
            "werden wurde noch auch nur mal nicht kein keine mit bei auf fuer im in an am als wie was wer wo ich wir du ihr es sie er " +
            "dass ob wenn dann also aber so da hier dort aus ueber unter bis ab um man",
    )

/** Wörter einer Bitte oder Frage, die nichts über das Thema sagen. */
private val REQUEST_WORDS =
    words(
        "schon bereits bitte aufgenommen aufnehmen aufnahme ergaenze ergaenzen ergaenzt information informationen stimmt falsch " +
            "richtig pruefe pruefen schau schauen nochmal anschauen anschaun lass uns gibt gibts haben hat habe",
    )

/** Wörter, die in fast jedem Satz zum Thema stehen und deshalb nichts unterscheiden. */
private val TOPIC_WORDS = words("verbindung verbindungen verbunden kommuniziert")

/** Wörter, die allein nichts über das Thema sagen: Funktionswörter, Wörter einer Bitte, der Modus und allgemeine Themenwörter. */
internal val STOPWORDS: Set<String> = FUNCTION_WORDS + REQUEST_WORDS + TOPIC_WORDS + MODES

/** Wörter, die für einen Fakt zählen: Inhaltswörter ab drei Zeichen. */
internal fun contentWords(tokens: List<String>): List<String> = tokens.filter { it.length >= MIN_CONTENT && it !in STOPWORDS }.distinct()
