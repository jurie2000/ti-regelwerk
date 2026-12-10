# 4 extract

Liest Abschnitte und schreibt Fakt-Kandidaten mit Prüfzitat.

**Eingabe:** `text/`, ein Arbeitspaket
**Ausgabe:** `candidates.yaml`, `coverage.yaml`, `coverage-result.yaml` (je Paket, nach `package-close` unter `pakete/<n>/`, nach `package-collect` wieder zusammen)

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

0. Schleife über die offenen Pakete, nacheinander und mit frischen Agents; Befehle `package-status`, `package-close` (nach `verify`), `package-collect` (vor `propose`) und `package-reset` (unfertiges Paket verwerfen) in `ablauf/umsetzung/PackageLoop.kt`. Der Fortschritt steht in `pakete/<n>/` (`umsetzung/PackageState.kt`).
1. Script `agent-input` mit `umsetzung/Packages.kt`: teilt die Abschnitte in Pakete zu höchstens 15 Abschnitten und 60.000 Zeichen (`Packages.MAX_SECTIONS`, `MAX_CHARS`); ein größerer Abschnitt bildet allein ein Paket. `packages.yaml` gilt für den ganzen Lauf: Weicht ein späterer Aufruf ab, bricht er ab.
2. Agent `extractor` (Skill `spec-sync-extract`): liest ein Paket und schreibt die Kandidaten.

## Prüfung

- Script `check --step extract` (`pruefung/ExtractCheck.kt`): Pflichtfelder, Textregeln für Aussagen, nur Abschnitte des Pakets.
- Script `coverage` (`pruefung/Coverage.kt`): jede Anforderung und jeder längere Text ist aufgenommen oder begründet verworfen.

**Nicht geprüft:** ob eine Aussage zum Zitat passt. Das ist Aufgabe von `verify`.

## Wer liest das Ergebnis

`verify`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
