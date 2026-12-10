# 6 propose

Dieser Schritt macht aus den geprüften Aussagen den Entwurf für `data/`. Zuerst vergibt ein Script jedem neuen Fakt
eine feste ID. Dann gleicht ein Agent die belegten Aussagen mit dem Bestand ab. Neues kommt hinzu, Geändertes wird
berichtigt, und der alte Stand wandert nach `previous`. Was er geändert hat und warum, steht in `proposal.md`. In `data/`
entsteht nur ein Entwurf, erst der Pull Request bringt ihn in den Bestand.

**Eingabe:** `candidates.yaml`, `verified.yaml`, `located.yaml`, `text/`, `auftrag.yaml`, `sources.yaml`, `scope.yaml`, `data/`
**Ausgabe:** `fact-ids.yaml`, `data/`, `proposal.md`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

0. In einem Schleifenlauf führt `package-collect` vorher alle Pakete zusammen (`candidates.yaml`, `verified.yaml`, `located.yaml`, `coverage.yaml`); `assign-ids` verlangt das. Ein zweites `package-collect` rechnet den Stand neu.
1. Script `assign-ids` (`umsetzung/AssignIds.kt`): vergibt die Fakt-IDs deterministisch.
2. Agent `bearbeiter` (Skill `spec-sync-propose`): gleicht mit dem Bestand ab und schreibt nach `data/`.

## Modus korrektur: Berichtigen und Lücke füllen

Bei `korrektur` gibt es zwei Fälle. Beim Berichtigen ändert der Agent Fakten, denen die Quelle widerspricht, und die ID bleibt. Beim Füllen
einer Lücke übernimmt er einen belegten Kandidaten, der noch nicht in `data/` steht, als neuen Fakt mit der ID aus `fact-ids.yaml`. Das gilt nur für
Quellen, die `sources.yaml` als unverändert führt, denn eine neue Fassung ist ein `spec`-Lauf. Außerdem muss der Inhalt zu `area` und
`keywords` aus `auftrag.yaml` passen. Die Einträge aus dem Auftrag, in deren Bereich der Fakt fällt, nehmen die neue ID in `basedOn` auf. Ihre Gültigkeit,
`summary` und `status` bleiben. Neue Einträge und neue Quellen entstehen dabei nie. Fehlt eine Verbindung oder ein Ablauf als Eintrag, nennt der Agent das
im PR-Text unter „Folgelauf“. Beides trägt `lastChange.type: korrektur`, bei der Lücke steht „Lücke“ in der `note`. Der Validator im PR-Modus prüft,
dass ein neuer Fakt denselben Typ trägt wie die geänderten Einträge des PR.

## Prüfung

Kein eigener Prüfschritt, geprüft wird in `validate` und `review`.

## Wer liest das Ergebnis

`validate`, `pr`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
