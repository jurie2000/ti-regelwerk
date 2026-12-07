# 1 triage

Übersetzt den Freitext-Auftrag in eine feste Datei, mit der die Scripts suchen können.

**Eingabe:** `auftrag` aus `state.json`
**Ausgabe:** `triage.yaml` (`mode`, `area`, `keywords`, `sourceHints`, `ids`, `question`)

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Ein LLM (Hauptsitzung, Skill `spec-sync-triage` Teil 1). Kein Script und kein eigener Agent.

- **Modus:** legt der Mensch fest, als erstes Wort im Command. Ohne Modus startet kein Lauf; ein leerer Auftrag heißt
  `spec` über alle Quellen.
- **Bereich, Stichworte, Dokumentnamen:** leitet das LLM aus dem Freitext ab. `sourceHints` stammen aus dem
  Modellwissen, an dieser Stelle ist noch nichts bei gematik nachgeschlagen.
- **Unklar:** Das LLM setzt `question`, statt zu raten.
- **`korrektur`:** Quelle und Begriffe übernimmt das LLM aus dem genannten Fakt in `data/facts`.

## Prüfung

Script `check --step triage` (`pruefung/TriageCheck.kt`): `mode` ist gültig (außer bei gesetzter `question`),
`keywords`, `sourceHints` und `ids` sind Listen.

**Nicht geprüft:** ob `mode` das erste Wort des Auftrags ist, ob `area` gesetzt ist, ob es 3 bis 10 Stichworte sind und
ob die Dokumentnamen stimmen.

## Wer liest das Ergebnis

`discover` und `scope` suchen mit `keywords` und `sourceHints` per Teilstring. Bei `neu` fangen Katalog und
`lueckenpruefer` Fehler ab, bei `spec` und `korrektur` nicht.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
