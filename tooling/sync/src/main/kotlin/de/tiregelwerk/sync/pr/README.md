# 8 pr

Dieser Schritt macht aus dem Entwurf einen Pull Request. Ein Script prüft zuerst den Entwurf wie `check --step propose`,
legt dann einen Branch an, pusht ihn (nie auf `main`, nie mit `--force`) und eröffnet den Pull Request gegen `main`. Der
PR-Text beginnt mit dem Änderungsentwurf aus `proposal.md`. Dazu erzeugt das Script einen Prüfbericht aus den Dateien
des Laufs: Was wurde gelesen, wie vollständig, was war offen.

**Eingabe:** `data/`, `proposal.md`, Ergebnisse des Laufs
**Ausgabe:** Pull Request, `pruefbericht.md`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Script `pr` (`umsetzung/Pr.kt`, `Report.kt`, `ReportInput.kt`). Den Prüfbericht erzeugt das Script aus den Lauf-Dateien und `data/`; er zitiert Texte der Agents. Der PR-Text beginnt mit `proposal.md`.

Fehlt `gh`, ist es nicht angemeldet (`gh auth status`) oder scheitert Push oder `gh`, stürzt das Script nicht ab: Der Branch
bleibt lokal, das Ergebnis hat keinen Link und nennt den Grund. Der Lauf hält dann mit `waiting_for_human` an. Nach der
Behebung ruft man `pr` erneut auf: Steht der Lauf auf einem Branch `sync/<modus>-*` mit sauberem `data/` und einem Commit
dort, legt das Script keinen zweiten Commit an, pusht erneut und gibt einen schon offenen PR zum Branch zurück, statt
einen zweiten zu eröffnen.

## Prüfung

Das Script bricht ab (kein Branch), wenn `check --step propose` Meldungen hat, auch bei den festen Überschriften von
`proposal.md`. Nie `--force`, nie Push auf `main`. Den Inhalt prüfen die nächsten Schritte.

## Wer liest das Ergebnis

`review`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
