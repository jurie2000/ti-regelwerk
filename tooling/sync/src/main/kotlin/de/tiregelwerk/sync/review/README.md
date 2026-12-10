# 9 review

Hier prüft ein Agent die geänderten Einträge des Pull Requests in einer Runde gegen `rules/daten.md`: Aufbau,
Formulierung, Belege, Status. Er ändert nichts, sondern schreibt alle Beobachtungen als Befunde in die lokale Liste
`review/<pr>.yaml`. Der Schritt `fix` arbeitet sie danach ab.

**Eingabe:** Pull Request
**Ausgabe:** `review/<pr>.yaml` mit Befunden (nur lokal)

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Agent `pruefer` (Skill `review-ablauf`). Kein Code in `tooling/sync`.

## Prüfung

Maßstab ist `rules/daten.md`, der Validator prüft die Befundliste.

## Wer liest das Ergebnis

`fix`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
