# 11 abnahme

Das ist die letzte Prüfung, bevor ein Mensch den Pull Request freigibt. Ein Agent hakt eine feste Liste ab: Sind alle
Befunde der Review behoben oder begründet widerlegt, und sind die Gates grün? Er sucht dabei nichts Neues, sondern
entscheidet nur „abgenommen“ oder „abgelehnt“, mit den offenen Punkten. Gemergt wird erst danach, und nur von einem
Menschen.

**Eingabe:** Pull Request, `review/<pr>.yaml` (nur lokal)
**Ausgabe:** abgenommen oder abgelehnt mit Punkten

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Agent `abnahme` (Skill `review-ablauf`). Kein Code in `tooling/sync`.

## Prüfung

Feste Checkliste `rules/abnahme.md`.

## Wer liest das Ergebnis

Ein Mensch gibt den Merge frei.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
