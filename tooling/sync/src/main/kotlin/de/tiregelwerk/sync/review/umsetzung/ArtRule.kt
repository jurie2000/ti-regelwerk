package de.tiregelwerk.sync.review.umsetzung

import de.tiregelwerk.model.EntryFields
import de.tiregelwerk.sync.review.umsetzung.ReviewFiles.ART_KORREKTUR
import de.tiregelwerk.sync.review.umsetzung.ReviewFiles.ART_SPEC

/** Zeile 10 und der Bestand (nichts löschen, `revision` +1): Regeln für alle Arten, reine Funktionen auf [FileState]. */
internal object ArtRule {
    /** Zeile, in der ein Verlust (gelöschter Eintrag oder Datei) gemeldet wird: dort, wo die Art `spec` oder `korrektur` ihn verbietet. */
    fun lossRow(art: String) =
        when (art) {
            ART_SPEC -> 11
            ART_KORREKTUR -> 12
            else -> 10
        }

    /** Zeile 10: Jeder neue oder geänderte Eintrag trägt als `lastChange.type` die Art des Modus. */
    fun check(
        art: String,
        f: FileState,
        rows: ReviewRows,
    ) {
        f.touched.forEach { (id, node) ->
            val type = EntryFields.lastChangeType(node)
            if (type != art) {
                rows.problem(
                    10,
                    "${f.file}:$id",
                    "Eintrag $id hat lastChange.type ${type.ifEmpty { "(fehlt)" }}, der Lauf hat den Modus $art",
                    "lastChange.type auf $art setzen oder die Änderung in einen PR der passenden Art verschieben",
                )
            }
        }
    }

    /** Nichts löschen; bei `spec` und `korrektur` erhöht jede Änderung `revision` um 1. */
    fun history(
        art: String,
        f: FileState,
        rows: ReviewRows,
    ) {
        f.missing.forEach {
            rows.problem(
                lossRow(art),
                "${f.file}:$it",
                "Eintrag $it fehlt im neuen Stand, er wurde gelöscht",
                "Eintrag wiederherstellen; Abgelaufenes verschiebt nur der archive-Befehl",
            )
        }
        if (art != ART_SPEC && art != ART_KORREKTUR) return
        f.touched.forEach { (id, node) ->
            val old = f.before[id] ?: return@forEach
            val expected = old.path("revision").asInt(0) + 1
            if (node.path("revision").asInt(0) != expected) {
                rows.problem(
                    lossRow(art),
                    "${f.file}:$id",
                    "Eintrag $id geändert, aber revision ist nicht ${old.path("revision").asInt(0)} plus 1",
                    "revision auf $expected setzen",
                )
            }
        }
    }
}
