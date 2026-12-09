# 8 propose

Arbeitet die belegten Aussagen als Entwurf in `data/` ein.

**Eingabe:** `candidates.yaml`, `verified.yaml`, `located.yaml`, `text/`, `triage.yaml`, `sources.yaml`, `scope.yaml`, `data/`
**Ausgabe:** `fact-ids.yaml`, `data/`, `proposal.md`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

1. Script `assign-ids` (`umsetzung/AssignIds.kt`): vergibt die Fakt-IDs deterministisch.
2. Agent `bearbeiter` (Skill `spec-sync-propose`): gleicht mit dem Bestand ab und schreibt nach `data/`.

## Modus korrektur: Berichtigen und Lücke füllen

Bei `korrektur` gibt es zwei Fälle. Beim Berichtigen ändert der Agent Fakten, denen die Quelle widerspricht, und die ID bleibt. Beim Füllen
einer Lücke übernimmt er einen belegten Kandidaten, der noch nicht in `data/` steht, als neuen Fakt mit der ID aus `fact-ids.yaml`. Das gilt nur für
Quellen, die `sources.yaml` als unverändert führt, denn eine neue Fassung ist ein `spec`-Lauf. Die Einträge aus dem Auftrag nehmen die neue
ID in `basedOn` auf. Neue Einträge und neue Quellen entstehen dabei nie. Beides trägt `lastChange.type: korrektur`, bei der Lücke steht
„Lücke“ in der `note`. Alle anderen neuen Kandidaten stehen im PR-Text unter „Folgelauf“.

## Prüfung

Kein eigener Prüfschritt, geprüft wird in `validate` und `review`.

## Wer liest das Ergebnis

`validate`, `pr`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
