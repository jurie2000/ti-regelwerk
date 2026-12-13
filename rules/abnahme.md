# Abnahme

Feste Checkliste für den Agent `abnahme`. Jede Zeile muss `ja` sein, sonst
lautet das Ergebnis `abgelehnt` mit der Liste der Zeilen, die nicht `ja`
sind, und je Zeile dem Grund.

Die Abnahme bewertet **nicht** neu und sucht **keine** neuen Probleme. Sie
prüft nur diese Liste.

1. Alle Gates sind grün, nach dem Fix: `./gradlew check`, Validator auf
   `data/` inklusive PR-Modus, bei Daten der Datenlint (Ergebnisse in
   `gates.txt`).
2. Jeder Befund in `review/<pr-nr>.yaml` ist `behoben` mit Nachweis (Commit
   oder Datei) oder `widerlegt` mit einem Beleg, der eine Regel, einen Test
   oder eine Messung nennt. Bei `behoben` zeigt der Diff der Fix-Commits
   (`fix.diff`) am `ort` die Änderung, die `fix` verlangt. Seit dem
   Review-Stand (`review-stand.yaml`, lokale Kopie, nicht committet) haben
   sich in der Datei nur `status` und `nachweis` geändert (Vergleich:
   `step4.diff`); kein Befund ist hinzugekommen oder entfallen.
3. Kein Befund ist nur formal behoben, z. B. Test gelöscht statt repariert,
   Prüfung abgeschaltet, Regel umgangen.
4. Der PR enthält genau eine Art: `spec`, `korrektur`, `neu`, `archiv`,
   `tooling` oder `regeln`.
5. Daten: Jeder vom Fix geänderte Eintrag entspricht `rules/daten.md` und dem
   Mustereintrag seiner Art in `rules/referenz/`.
6. Daten: Keine neuen Felder, Enum-Werte oder Formeln ohne eigenen PR der
   Art `regeln`. Neue Begriffe in `rules/vocabulary.yaml` mit Beleg und
   Nennung im PR-Text sind erlaubt, bestehende Einträge dort bleiben
   unverändert (außer in einem PR der Art `regeln`).
7. Nichts außerhalb des Umfangs des PR ist geändert (gesamter Diff:
   `full.diff`); der Fix ändert nichts, das zu keinem Befund gehört.
8. Der PR-Text (`pr-text.md`) ist vollständig: Art, Anzahl der Befunde je
   Schwere und Status (keine Einzelbefunde), offene Punkte.

## Ergebnis

```yaml
ergebnis: abgenommen        # abgenommen | abgelehnt
punkte:                     # nur bei abgelehnt
  - zeile: 3
    grund: B-02 ist behoben, indem der Test entfernt wurde.
```

Bei `abgelehnt` werden nur die genannten Punkte behoben, danach folgt eine
neue Abnahme. Nach der zweiten Ablehnung entscheidet die menschliche Freigabe.
