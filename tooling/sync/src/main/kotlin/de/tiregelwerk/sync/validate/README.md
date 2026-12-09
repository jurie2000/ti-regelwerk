# 7 validate

Prüft den Entwurf technisch.

**Eingabe:** `data/` im Worktree
**Ausgabe:** Meldungen

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Die Hauptsitzung führt die Gates selbst aus. Kein Code in `tooling/sync`.

## Prüfung

`./gradlew check` und der Validator aus `tooling/validate`.

## Wer liest das Ergebnis

`pr`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
