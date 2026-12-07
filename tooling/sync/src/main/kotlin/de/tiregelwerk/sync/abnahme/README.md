# 13 abnahme

Endkontrolle vor der menschlichen Freigabe.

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
