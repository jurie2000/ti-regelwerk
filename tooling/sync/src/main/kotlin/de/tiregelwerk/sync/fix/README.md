# 12 fix

Behebt alle Befunde.

**Eingabe:** Pull Request, `review/<pr>.yaml` (nur lokal)
**Ausgabe:** Befunde bzw. Entscheidung

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Agent `bearbeiter`; die Hauptsitzung führt die Befundliste. Kein Code in `tooling/sync`.

## Prüfung

Gates erneut; an der Befundliste ändern sich nur `status` und `nachweis`.

## Wer liest das Ergebnis

`abnahme`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
