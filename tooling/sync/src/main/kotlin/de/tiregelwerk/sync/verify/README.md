# 5 verify

Dieser Schritt kontrolliert, ob jede Aussage wirklich im Dokument steht. Zuerst sucht ein Script das wörtliche Zitat im
Abschnitt und hält die Fundstelle fest. Dann liest ein zweiter Agent, der die Aussage nicht geschrieben hat, die Stelle
und urteilt unabhängig. Er sucht Ausnahmen und stellt Gegenfragen. Das Urteil lautet „belegt“, „teilweise“ oder
„verworfen“, jeweils mit Grund. Nur Belegtes geht weiter.

**Eingabe:** `candidates.yaml`, `text/`
**Ausgabe:** `located.yaml`, `verified.yaml`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

1. Script `locate` (`umsetzung/Locate.kt`): findet das Prüfzitat im Abschnitt.
2. Agent `gegenpruefer` (Skill `spec-sync-verify`): urteilt und stellt Gegenfragen.
3. Script `package-close`: legt die Dateien des Pakets unter `pakete/<n>/` ab.

## Prüfung

Script `check --step verify` (`pruefung/VerifyCheck.kt`): jeder auffindbare Kandidat hat ein gültiges Urteil mit Grund.

**Nicht geprüft:** ob das Urteil inhaltlich richtig ist.

## Wer liest das Ergebnis

`propose` übernimmt nur `belegt` und `teilweise` mit Ersatzaussage.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
