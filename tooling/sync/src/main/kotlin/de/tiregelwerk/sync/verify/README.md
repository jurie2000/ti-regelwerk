# 5 verify

Dieser Schritt kontrolliert, ob jede Aussage wirklich im Dokument steht. Zuerst sucht ein Script das wörtliche Zitat im
Abschnitt und hält die Fundstelle fest. Dann liest ein zweiter Agent, der die Aussage nicht geschrieben hat, die Stelle
und urteilt unabhängig. Er sucht Ausnahmen und stellt Gegenfragen. Das Urteil lautet „belegt“, „teilweise“, „nicht_belegt“,
„widersprüchlich“ oder „nicht_auffindbar“, jeweils mit Grund. Nur Belegtes und Teilweises geht weiter.

**Eingabe:** `candidates.yaml`, `text/`
**Ausgabe:** `located.yaml`, `verified.yaml`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

1. Script `locate` (`umsetzung/Locate.kt`): findet das Prüfzitat im Abschnitt. Es warnt, wenn das Zitat im Abschnitt
   mehrfach vorkommt oder der Satz mehrere verschiedene Schlüsselwörter hat; dann sinkt `confidence` auf `mittel`. Die
   Fundstelle bleibt der erste Treffer, der Bericht nennt die Warnung unter „Was prüfen?“.
   `Locate.quoteFound` ist dieselbe Suche ohne Fundstelle; `check --step extract` (`extract/pruefung/ExtractCheck.kt`) nutzt sie, damit ein falsches Zitat schon beim `extract` auffällt.
2. Agent `gegenpruefer` (Skill `spec-sync-verify`): urteilt und stellt Gegenfragen.
3. Script `package-close`: legt die Dateien des Pakets unter `pakete/<n>/` ab.

## Prüfung

Script `check --step verify` (`pruefung/VerifyCheck.kt`): jeder auffindbare Kandidat hat ein gültiges Urteil mit Grund.
Außerdem gilt:

- Ein `locator` im Urteil ist ein Objekt und stimmt mit `located.yaml` überein; ohne Eintrag dort ist er ein Fehler.
- `counterChecks` haben `where`, `finding` und ein erlaubtes `effect`.
- Fragen haben `q` und eine erlaubte `class`; `beantwortet` und `quelle_fehlt` haben `answer`, `entscheidung` hat
  `blocking` (`ja` oder `nein`), andere Klassen haben keins.
- `followUp` hat `source`, `section`, `quote` und `statement`; die Aussage besteht den Datenlint.

**Nicht geprüft:** ob das Urteil inhaltlich richtig ist.

## Wer liest das Ergebnis

`propose` übernimmt nur `belegt` und `teilweise` mit Ersatzaussage.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
