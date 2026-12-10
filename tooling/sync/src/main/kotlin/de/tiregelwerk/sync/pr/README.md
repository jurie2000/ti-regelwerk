# 8 pr

Dieser Schritt macht aus dem Entwurf einen Pull Request. Ein Script legt einen Branch an, pusht ihn (nie auf `main`, nie
mit `--force`) und eröffnet den Pull Request gegen `main`. Der PR-Text beginnt mit dem Änderungsentwurf aus
`proposal.md`. Dazu erzeugt das Script einen Prüfbericht aus den Dateien des Laufs: Was wurde gelesen, wie vollständig,
was war offen.

**Eingabe:** `data/`, `proposal.md`, Ergebnisse des Laufs
**Ausgabe:** Pull Request, `pruefbericht.md`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Script `pr` (`umsetzung/Pr.kt`, `Report.kt`, `ReportInput.kt`). Den Prüfbericht erzeugt das Script aus den Lauf-Dateien und `data/`; er zitiert Texte der Agents. Der PR-Text beginnt mit `proposal.md`.

## Prüfung

Nie `--force`, nie Push auf `main`. Den Inhalt prüfen die nächsten Schritte.

## Wer liest das Ergebnis

`review`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
