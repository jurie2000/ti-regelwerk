# Vorbereitung

Stellt sicher, dass ein Lauf sicher starten kann, bevor ein Agent arbeitet.

**Eingabe:** Auftrag aus dem Command
**Ausgabe:** eigener Arbeitsordner (Worktree), `state.json`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Die Hauptsitzung (LLM) legt Lauf-ID und Worktree an.

## Prüfung

Script `preflight` (`pruefung/Preflight.kt`): Worktree, Stand gegenüber `origin/main`, Ordner, Hooks und Gleichstand mit dem Haupt-Checkout.

## Wer liest das Ergebnis

Alle folgenden Schritte arbeiten in diesem Worktree.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
