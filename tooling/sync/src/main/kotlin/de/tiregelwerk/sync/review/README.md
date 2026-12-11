# 9 review

Hier prüft ein Agent die geänderten Einträge des Pull Requests in einer Runde gegen `rules/daten.md`: Aufbau,
Formulierung, Belege, Status. Er ändert nichts und antwortet mit Checkliste und Befunden. Das Tool `review-list` macht
daraus die lokale Liste `review/<pr>.yaml`. Der Schritt `fix` arbeitet sie danach ab. Der Schritt gehört zum Pflege-Lauf;
einen Daten-PR von Hand (ohne Lauf, etwa ein Archiv-PR) führt der Skill `review-ablauf` ohne diese Werkzeuge.

**Eingabe:** Pull Request, `state.json` mit der PR-URL
**Ausgabe:** `review-input.yaml`, `review-answer.yaml`, `review/<pr>.yaml` mit Befunden (nur lokal), `review-stand.yaml`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

1. `agent-input --agent pruefer` (`ablauf/umsetzung/AgentInput.kt`, `umsetzung/ReviewInput.kt`) schreibt `review-input.yaml`: PR-Nummer aus `state.json`, Art aus dem Modus des
   Auftrags und die gegenüber `origin/main` geänderten, noch vorhandenen Dateien unter `data/` (gelöschte fehlen, ein Archiv-Befehl
   verschiebt sie nach `archive/`). Die Basis ist `origin/main`, mit `--base <ref>` einstellbar wie beim Validator. Ohne PR (Schritt `pr` fehlt) oder ohne
   Änderung bricht der Befehl ab. Dazu schreibt es unter `maschinell` je Datei den Maschinenteil der Zeilen 10 bis 12
   (`umsetzung/ReviewMachine.kt`, Vergleich mit dem Stand der Basis per `git show`), siehe unten.
2. Agent `pruefer` (Skill `review-ablauf`) antwortet mit `checkliste` und `befunde` ohne die Zeilen, die `maschinell` schon
   entscheidet; die Hauptsitzung legt die Antwort unverändert als `review-answer.yaml` ab.
3. `check --step review` (`pruefung/ReviewCheck.kt`) prüft die Antwort. `review-list` (`umsetzung/ReviewList.kt`) schreibt danach `review/<pr>.yaml` mit abgeleiteten Sichten und
   `nachweis: null` (die Befunde aus `maschinell` hängt es mit den nächsten freien IDs an: Sicht `aenderungsart`, Schwere
   `hoch`, Regel `CLAUDE.md`) sowie die Kopie `review-stand.yaml` für den Vergleich nach `fix`. Eine Sicht ist `geprueft`, wenn für
   irgendeinen Eintrag eine ihrer Zeilen nicht `nicht betroffen` ist oder ein Befund zu ihr gehört, sonst
   `nicht-betroffen` mit festem Grund. Bei einer ungültigen Antwort, einer anderen PR-Nummer als in `state.json` oder
   einer schon vorhandenen Liste schreibt es nichts: Ein zweiter Aufruf nach `fix` würde Status und Fixpunkt
   zurücksetzen.

## Maschinenteil der Zeilen 10 bis 12

Was eine Maschine prüft, prüft kein Agent. `maschinell` hat je geänderter Datei `antworten` (Zeile 10 bis 12 mit `ok`,
`nicht betroffen` oder `befund`) und `befunde` (`zeile`, `ort`, `befund`, `fix`). Eine Zeile, die dort steht, beantwortet der
`pruefer` nicht; fehlt sie, bleibt sie bei ihm.

- **Zeile 10:** Jeder geänderte oder neue Eintrag hat `lastChange.type` gleich dem Modus des Auftrags, sonst `befund`. Ist
  das erfüllt, fehlt die Zeile: Ob die Art fachlich stimmt (TI geändert oder wir lagen falsch), entscheidet der `pruefer`.
- **Zeile 11** (nur `spec`, nur Dateien unter `data/model/`, die es auf der Basis schon gab): ID gleich, `validFrom` neuer,
  genau ein neuer Stand vorn in `previous` mit `validFrom` und den Werten des alten Standes, nur den geänderten Feldern
  (dazu `validUntil`, `basedOn`, `status`), die älteren Stände unverändert dahinter. Sonst `nicht betroffen`. Das Datum von
  `validUntil` im alten Stand prüft niemand, dafür gibt es keine Regel.
- **Zeile 12** (nur `korrektur`): Ein berichtigter Fakt (es gab ihn schon, `lastChange.type: korrektur`) hat alle Einträge mit
  ihm in `basedOn` namentlich in `proposal.md` des Laufs (fehlt die Datei, gilt sie als leer). Ein neuer Fakt mit diesem Typ
  (Lücke) hat `revision: 1`, „Lücke“ in der `note` und mindestens einen Eintrag mit seiner ID in `basedOn`. Neue Dateien unter
  `data/model/` oder `data/sources/` und geänderte `validFrom` oder `validUntil` sind Befunde. Sonst `nicht betroffen`.

## Prüfung

Maßstab ist `rules/daten.md`. `check --step review` prüft `pr` und `art` der Eingabe, die Form von `maschinell` (jede geänderte Datei einmal, nur Zeilen 10 bis 12, jeder
`befund` mit Befund und umgekehrt) und die Form der Antwort: jede geänderte Datei hat alle 14 Zeilen außer denen aus `maschinell`
mit `ok`, `nicht betroffen` oder `befund B-nn`; jeder Befund wird von einer Zeile seiner Sicht genannt, hat einen Fix
und einen `ort` in einer vorhandenen Datei unter `data/` ohne Zeilennummer. Ob ein Urteil fachlich stimmt, prüft das
nicht; die Befundliste prüft danach der Validator.

## Wer liest das Ergebnis

`fix`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
