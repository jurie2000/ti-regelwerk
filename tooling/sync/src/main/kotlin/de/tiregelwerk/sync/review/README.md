# 9 review

Hier prüft ein Agent die geänderten Einträge des Pull Requests in einer Runde gegen `rules/daten.md`: Aufbau,
Formulierung, Belege, Status. Er ändert nichts, sondern schreibt alle Beobachtungen als Befunde in die lokale Liste
`review/<pr>.yaml`. Der Schritt `fix` arbeitet sie danach ab.

**Eingabe:** Pull Request, `state.json` mit der PR-URL
**Ausgabe:** `review-input.yaml`, `review-answer.yaml`, `review/<pr>.yaml` mit Befunden (nur lokal), `review-stand.yaml`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

1. `agent-input --agent pruefer` schreibt `review-input.yaml`: PR-Nummer aus `state.json`, Art aus dem Modus des
   Auftrags und die gegenüber `origin/main` geänderten Dateien unter `data/`. Ohne PR (Schritt `pr` fehlt) oder ohne
   Änderung bricht der Befehl ab.
2. Agent `pruefer` (Skill `review-ablauf`) antwortet mit `checkliste` und `befunde`; die Hauptsitzung legt die Antwort
   unverändert als `review-answer.yaml` ab.
3. `check --step review` prüft die Antwort. `review-list` schreibt danach `review/<pr>.yaml` mit abgeleiteten Sichten und
   `nachweis: null` sowie die Kopie `review-stand.yaml` für den Vergleich nach `fix`. Bei einer ungültigen Antwort
   schreibt es nichts.

## Prüfung

Maßstab ist `rules/daten.md`. `check --step review` prüft die Form der Antwort: jede geänderte Datei hat alle 14 Zeilen
mit `ok`, `nicht betroffen` oder `befund B-nn`; jeder Befund wird von einer Zeile seiner Sicht genannt, hat einen Fix
und einen `ort` in einer vorhandenen Datei unter `data/` ohne Zeilennummer. Ob ein Urteil fachlich stimmt, prüft das
nicht; die Befundliste prüft danach der Validator.

## Wer liest das Ergebnis

`fix`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
