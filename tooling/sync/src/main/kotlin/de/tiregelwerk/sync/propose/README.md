# 8 propose

Arbeitet die belegten Aussagen als Entwurf in `data/` ein.

**Eingabe:** `candidates.yaml`, `verified.yaml`, `located.yaml`, `text/`, `triage.yaml`, `sources.yaml`, `scope.yaml`, `data/`
**Ausgabe:** `fact-ids.yaml`, `data/`, `proposal.md`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

1. Script `assign-ids` (`umsetzung/AssignIds.kt`): vergibt die Fakt-IDs deterministisch.
2. Agent `bearbeiter` (Skill `spec-sync-propose`): gleicht mit dem Bestand ab und schreibt nach `data/`.

## Prüfung

Kein eigener Prüfschritt, geprüft wird in `validate` und `review`.

## Wer liest das Ergebnis

`validate`, `pr`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
