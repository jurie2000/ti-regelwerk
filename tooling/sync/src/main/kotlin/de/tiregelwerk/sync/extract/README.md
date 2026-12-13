# 4 extract

Dieser Schritt liest die Abschnitte und hält jede Aussage einzeln fest. Ein Agent bekommt einen Stapel Abschnitte (ein
Arbeitspaket) und schreibt daraus Kandidaten: je eine Aussage in eigenen Worten, mit Bedingung und Auslöser, und mit
einem wörtlichen Zitat als Beleg. Danach rechnet ein Werkzeug nach, ob jede Anforderung und jeder längere Text entweder zu
einer Aussage geworden ist oder mit Grund weggelassen wurde. Ob eine Aussage zum Zitat passt, prüft erst der nächste
Schritt, `verify`.

**Eingabe:** `text/`, ein Arbeitspaket
**Ausgabe:** `candidates.yaml`, `coverage.yaml`, `coverage-result.yaml` (je Paket, nach `package-close` unter `pakete/<n>/`, nach `package-collect` wieder zusammen)

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

0. Schleife über die offenen Pakete, nacheinander und mit frischen Agents; Befehle `package-status`, `package-close` (nach `verify`), `package-collect` (vor `propose`) und `package-reset` (unfertiges Paket verwerfen) in `ablauf/umsetzung/PackageLoop.kt`. Der Fortschritt steht in `pakete/<n>/` (`umsetzung/PackageState.kt`).
1. Script `agent-input` mit `umsetzung/Packages.kt`: teilt die Abschnitte in Pakete zu höchstens 15 Abschnitten und 60.000 Zeichen (`Packages.MAX_SECTIONS`, `MAX_CHARS`); ein größerer Abschnitt bildet allein ein Paket. `packages.yaml` gilt für den ganzen Lauf: Weicht ein späterer Aufruf ab, bricht er ab.
2. Agent `extractor` (Skill `spec-sync-extract`): liest ein Paket und schreibt die Kandidaten.

## Prüfung

- Script `check --step extract` (`pruefung/ExtractCheck.kt`): Pflichtfelder, Textregeln für Aussagen, Prüfzitat im Text des Abschnitts (sobald `sections` gelaufen ist; nutzt `Locate.quoteFound` aus `verify`), nur Abschnitte des Pakets.
- Script `coverage` (`pruefung/Coverage.kt`): jede Anforderung und jeder längere Text ist aufgenommen oder begründet verworfen.
  Ausnahme Modus `korrektur`: Anforderungen, deren Text kein Stichwort des Auftrags enthält, gelten als „außerhalb des Auftrags“
  (`sections/umsetzung/Anforderungsfilter.kt`, gleiche Rechnung wie in `agent-input`). Sie sind nicht offen, stehen aber mit ID im
  Ergebnis und im Prüfbericht und bleiben für einen Folgelauf. Eine ID aus `requirements.yaml`, die der Text nicht als Block trägt, bleibt offen.
  In `spec` und `neu` gilt die Ausnahme nicht.
  Gibt es zu einer Anforderung weitere Fassungen (`A_1` und `A_1-02`), nennt die `note` ihres Kandidaten jede andere Fassung mit ID.

**Nicht geprüft:** ob eine Aussage zum Zitat passt. Das ist Aufgabe von `verify`.

## Wer liest das Ergebnis

`verify`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
