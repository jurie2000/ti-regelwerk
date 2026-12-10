# 10 fix

Hier werden die Befunde der Review abgearbeitet. Ein Agent korrigiert die Einträge in `data/`, bis jeder Befund
behoben oder mit Nachweis widerlegt ist. In der Befundliste ändern sich dabei nur `status` und `nachweis`. Anschließend
laufen die Gates noch einmal.

**Eingabe:** Pull Request, `review/<pr>.yaml` (nur lokal)
**Ausgabe:** berichtigte `data/`, `status` und `nachweis` in `review/<pr>.yaml`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Agent `bearbeiter`; die Hauptsitzung führt die Befundliste. Kein Code in `tooling/sync`.

## Prüfung

Gates erneut; an der Befundliste ändern sich nur `status` und `nachweis`.

## Wer liest das Ergebnis

`abnahme`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
