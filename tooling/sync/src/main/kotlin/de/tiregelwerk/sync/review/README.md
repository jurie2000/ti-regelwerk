# 11 review

Eine Review-Runde über die geänderten Daten.

**Eingabe:** Pull Request, `review/<pr>.yaml` (nur lokal)
**Ausgabe:** Befunde bzw. Entscheidung

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Agent `pruefer` (Skill `review-ablauf`). Kein Code in `tooling/sync`.

## Prüfung

Maßstab ist `rules/daten.md`, der Validator prüft die Befundliste.

## Wer liest das Ergebnis

`fix`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
