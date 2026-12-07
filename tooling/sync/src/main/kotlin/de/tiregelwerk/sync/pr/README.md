# 10 pr

Legt Branch und Pull Request mit Prüfbericht an.

**Eingabe:** `data/`, `proposal.md`, Ergebnisse des Laufs
**Ausgabe:** Pull Request, `pruefbericht.md`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Script `pr` (`umsetzung/Pr.kt`, `Report.kt`, `ReportInput.kt`). Der Prüfbericht enthält keinen LLM-Text.

## Prüfung

Nie `--force`, nie Push auf `main`. Den Inhalt prüfen die nächsten Schritte.

## Wer liest das Ergebnis

`review`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
