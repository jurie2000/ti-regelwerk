# 9 review

Hier prüft ein Agent die geänderten Einträge des Pull Requests in einer Runde gegen `rules/daten.md`: Aufbau,
Formulierung, Belege, Status. Er ändert nichts und antwortet mit Checkliste und Befunden. Das Tool `review-list` macht
daraus die lokale Liste `review/<pr>.yaml`. Der Schritt `fix` arbeitet sie danach ab. Der Schritt gehört zum Pflege-Lauf;
einen Daten-PR von Hand (ohne Lauf, etwa ein Archiv-PR) führt der Skill `review-ablauf` ohne diese Werkzeuge.

**Eingabe:** Pull Request, `state.json` mit der PR-URL
**Ausgabe:** `review-input.yaml`, `review-answer.yaml`, `review/<pr>.yaml` mit Befunden (nur lokal), `review-stand.yaml`, `review-commit.txt`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

1. `agent-input --agent pruefer` (`ablauf/umsetzung/AgentInput.kt`, `umsetzung/ReviewInput.kt`) schreibt `review-input.yaml`: PR-Nummer aus `state.json`, Art aus dem Modus des
   Auftrags und die gegenüber `origin/main` geänderten, noch vorhandenen Dateien unter `data/` (gelöschte fehlen, ein Archiv-Befehl
   verschiebt sie nach `archive/`). Die Basis ist `origin/main`, mit `--base <ref>` einstellbar wie beim Validator. Ohne PR (Schritt `pr` fehlt) oder ohne
   Änderung bricht der Befehl ab.
2. Agent `pruefer` (Skill `review-ablauf`) antwortet mit `checkliste` und `befunde`; die Hauptsitzung legt die Antwort
   unverändert als `review-answer.yaml` ab.
3. `check --step review` (`pruefung/ReviewCheck.kt`) prüft die Antwort. `review-list` (`umsetzung/ReviewList.kt`) schreibt danach `review/<pr>.yaml` mit abgeleiteten Sichten und
   `nachweis: null` sowie die Kopie `review-stand.yaml` für den Vergleich nach `fix` und den geprüften Commit `review-commit.txt` für die Abnahme. Eine Sicht ist `geprueft`, wenn für
   irgendeinen Eintrag eine ihrer Zeilen nicht `nicht betroffen` ist oder ein Befund zu ihr gehört, sonst
   `nicht-betroffen` mit festem Grund. Bei einer ungültigen Antwort, einer anderen PR-Nummer als in `state.json` oder
   einer schon vorhandenen Liste schreibt es nichts: Ein zweiter Aufruf nach `fix` würde Status und Fixpunkt
   zurücksetzen.

## Prüfung

Maßstab ist `rules/daten.md`. `check --step review` prüft `pr` und `art` der Eingabe und die Form der Antwort: jede geänderte Datei hat alle 14 Zeilen
mit `ok`, `nicht betroffen` oder `befund B-nn`; jeder Befund wird von einer Zeile seiner Sicht genannt, hat einen Fix
und einen `ort` in einer vorhandenen Datei unter `data/` ohne Zeilennummer. Ob ein Urteil fachlich stimmt, prüft das
nicht; die Befundliste prüft danach der Validator.

## Wer liest das Ergebnis

`fix`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
