# 9 review

Hier prüft ein Agent die geänderten Einträge des Pull Requests in einer Runde gegen `rules/daten.md`: Aufbau,
Formulierung, Belege, Status. Er ändert nichts und antwortet mit Checkliste und Befunden. Das Tool `review-list` macht
daraus die lokale Liste `review/<pr>.yaml`. Der Schritt `fix` arbeitet sie danach ab. Der Schritt gehört zum Pflege-Lauf;
einen Daten-PR von Hand (ohne Lauf, etwa ein Archiv-PR) führt der Skill `review-ablauf` ohne Pflege-Lauf: `review-list` entfällt, `review-init` legt dort Fixpunkt und Commit an (siehe unten).

**Eingabe:** Pull Request, `state.json` mit der PR-URL
**Ausgabe:** `review-input.yaml`, `review-answer.yaml`, `review/<pr>.yaml` mit Befunden (nur lokal), `review-stand.yaml`, `review-commit.txt`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

1. `agent-input --agent pruefer` (`ablauf/umsetzung/AgentInput.kt`, `umsetzung/ReviewInput.kt`) schreibt `review-input.yaml`: PR-Nummer aus `state.json`, Art aus dem Modus des
   Auftrags und die gegenüber `origin/main` geänderten, noch vorhandenen Dateien unter `data/` (ohne Umbenennungserkennung: eine
   Umbenennung ist eine gelöschte und eine neue Datei; gelöschte fehlen). Die Basis ist `origin/main`, mit `--base <ref>`
   einstellbar wie beim Validator. Ohne PR (Schritt `pr` fehlt) oder ohne Änderung bricht der Befehl ab. Dazu schreibt es unter
   `maschinell` je Datei die Vorabprüfung der Zeilen 10 bis 12, siehe unten.
2. Agent `pruefer` (Skill `review-ablauf`) antwortet mit `checkliste` und `befunde` für alle 14 Zeilen, auch 10 bis 12; die
   Hauptsitzung legt die Antwort unverändert als `review-answer.yaml` ab. Die Vorabprüfung ist eine Hilfe, keine Entscheidung.
3. `check --step review` (`pruefung/ReviewCheck.kt`) prüft die Antwort und von `maschinell` nur die Form. `review-list`
   (`umsetzung/ReviewList.kt`) schreibt danach `review/<pr>.yaml` mit abgeleiteten Sichten und `nachweis: null` sowie die Kopie
   `review-stand.yaml` für den Vergleich nach `fix` und den geprüften Commit `review-commit.txt` für die Abnahme. Die Befunde aus `maschinell` hängt es nach denen des `pruefer` an
   (nächste freie IDs, Sicht `aenderungsart`, Schwere und Regel je Zeile: 10 und 12 `hoch` und `CLAUDE.md`, 11 `mittel` und
   `rules/daten.md#previous`). Eine Sicht ist `geprueft`, wenn für irgendeinen Eintrag eine ihrer Zeilen (Antwort des `pruefer`
   oder der Vorabprüfung) nicht `nicht betroffen` ist oder ein Befund zu ihr gehört, sonst `nicht-betroffen` mit festem Grund.
   Bei einer ungültigen Antwort (auch fehlendes `maschinell`), einer anderen PR-Nummer als in `state.json` oder einer schon
   vorhandenen Liste schreibt es nichts: Ein zweiter Aufruf nach `fix` würde Status und Fixpunkt zurücksetzen.

### Maschinenteil der Zeilen 10 bis 12

Was eine Maschine prüft, prüft kein Agent, aber sie entscheidet hier nichts allein. `maschinell` hat je geänderter Datei
`antworten` (nur Zeile 10 bis 12 mit `ok`, `nicht betroffen` oder `befund`; eine Zeile ohne mögliche Aussage fehlt) und `befunde`
(`zeile`, `ort`, `befund`, `fix`). Der `pruefer` beantwortet die Zeilen trotzdem selbst und wiederholt die Befunde nicht.
Das Werkzeug liest nur aus git (Stand der Basis per `git show <merge-base>:<pfad>`, Kopfstand per `git show HEAD:<pfad>`) und prüft
nur `.yaml`-Dateien unter `data/model/`, `data/facts/` und `data/sources/`; `data/meta.yaml` und `data/LICENSE` bekommen leere
`antworten` und keinen Befund. Aufbau: `ReviewSource` (git), `ArtRule`, `PreviousRule`, `CorrectionRule` (reine Regeln je Zeile), `ReviewMachine` (Ablauf).

- **Zeile 10:** Jeder geänderte oder neue Eintrag hat `lastChange.type` gleich dem Modus des Auftrags, sonst `befund`. Ist
  das erfüllt, fehlt die Zeile: Ob die Art fachlich stimmt (TI geändert oder wir lagen falsch), entscheidet der `pruefer`.
- **Zeile 11** (nur `spec`, nur Dateien unter `data/model/` mit genau einem Eintrag mit ID, die es auf der Basis schon gab): ID
  gleich, `validFrom` neuer, genau ein neuer Stand vorn in `previous` mit `validFrom` und den Werten des alten Standes, nur den
  geänderten Feldern (dazu `validUntil`, `basedOn`, `status`), die älteren Stände unverändert dahinter. Ein Feld, das nur im neuen
  Stand steht, darf fehlen oder vorkommen. Ohne genau einen Eintrag mit ID auf einer Seite fehlt die Zeile, sonst `nicht betroffen`.
  Das Datum von `validUntil` im alten Stand prüft niemand, dafür gibt es keine Regel.
- **Zeile 12** (nur `korrektur`): Ein berichtigter Fakt (es gab ihn schon, die Aussage ändert sich oder `lastChange.type` ist
  `korrektur`) hat alle Einträge mit ihm in `basedOn` (Basis und Kopfstand zusammen, auch in `previous` und `steps`) in
  `proposal.md` des Laufs (fehlt die Datei, gilt sie als leer). Die Suche ist eine Suche nach dem ganzen Wort: Eine ID als
  Prosa ohne Aufzählung zählt als genannt, ein Teil einer längeren ID nicht. Ein neuer Fakt mit Typ `korrektur` (Lücke) hat
  `revision: 1`, „Lücke“ in der `note` und mindestens einen Eintrag mit seiner ID in `basedOn`. Neue Dateien unter `data/model/` oder
  `data/sources/`, geänderte `validFrom` oder `validUntil` und ein geändertes `previous` sind Befunde.
- **Verlust und `revision`** (in der Zeile der Art: 11 bei `spec`, 12 bei `korrektur`, 10 bei `neu`): Ein Eintrag der Basis, der
  im Kopfstand fehlt, und eine gelöschte Datei unter `data/` sind Befunde (CLAUDE.md: Nichts löschen). Ausnahme: eine Datei, die
  der Archiv-Befehl nach `archive/<Jahr>/…` verschoben hat. Die Löschung einer Datei hängt an der ersten geänderten Datei.
  Bei `spec` und `korrektur` muss `revision` eines geänderten Eintrags genau die alte plus 1 sein.

Das Einlesen (`PrMode.entries`) liegt im Validator und wird hier benutzt. Die `basedOn`-Sammlung (aktueller Stand, `previous`, `steps`)
und das Lesen von `lastChange.type` an Einträgen stehen einmal in `EntryFields` (Modul `model`), für den YAML-Baum (`PrMode`, `ReviewSource`,
`ArtRule`, `CorrectionRule`, `Report`) und für das typisierte Modell (`Scope`); nur `ProposeCheck` liest `lastChange.type` von Fakten nullbar; `EntryFieldsTest` hält beide Sichten gleich. Zwei Typprüfungen bleiben, sie fragen Verschiedenes:
`PrMode` meldet einen PR, der `spec` und `korrektur` mischt (ohne den Modus zu kennen), die Zeile 10 den Typ, der vom Modus des Laufs abweicht.

## `review-init`: Hand-Fälle

Für PRs ohne Pflege-Lauf (Code-PRs, Daten-PRs von Hand) legt `review-init --pr <nr>` nach dem Schreiben von `review/<nr>.yaml` und vor dem
Fix `runs/review-<nr>/review-stand.yaml` (Kopie der Befundliste) und `review-commit.txt` (`git rev-parse HEAD`) an. Es überschreibt nie:
beide Dateien halten den Stand von `fix`. Er läuft auf dem geprüften PR-Stand und lehnt uncommittete Änderungen an versionierten Dateien ab,
sonst hielte der Commit einen anderen Stand fest. Scheitert das Anlegen, bleibt keine einzelne Datei zurück. Im Pflege-Lauf schreibt `review-list` dieselben Dateien.

## Prüfung

Maßstab ist `rules/daten.md`. `check --step review` prüft `pr` und `art` der Eingabe, die Form von `maschinell` (jede geänderte Datei einmal, nur Zeilen 10 bis 12, jeder
`befund` mit Befund und umgekehrt) und die Form der Antwort: jede geänderte Datei hat alle 14 Zeilen
mit `ok`, `nicht betroffen` oder `befund B-nn`; jeder Befund wird von einer Zeile seiner Sicht genannt, hat einen Fix
und einen `ort` in einer vorhandenen Datei unter `data/` ohne Zeilennummer. Ob ein Urteil fachlich stimmt, prüft das
nicht; die Befundliste prüft danach der Validator.

## Wer liest das Ergebnis

`fix`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
