# 11 abnahme

Das ist die letzte Prüfung, bevor ein Mensch den Pull Request freigibt. Ein Agent hakt eine feste Liste ab: Sind alle
Befunde der Review behoben oder begründet widerlegt, und sind die Gates grün? Er sucht dabei nichts Neues, sondern
entscheidet nur „abgenommen“ oder „abgelehnt“, mit den offenen Punkten. Gemergt wird erst danach, und nur von einem
Menschen.

**Eingabe:** `abnahme/pr-text.md` und `abnahme/gates.txt` (von der Hauptsitzung), `review/<pr>.yaml` (nur lokal), `review-stand.yaml`,
`review-commit.txt`
**Ausgabe:** `abnahme/step4.diff`, `abnahme/fix.diff`, `abnahme/full.diff`; abgenommen oder abgelehnt mit Punkten

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Die Diffs sind zu groß, um sie als Text in den Auftrag zu legen. `agent-input --agent abnahme`
(`ablauf/umsetzung/AgentInput.kt`, `umsetzung/AbnahmeInput.kt`) schreibt sie darum nach `runs/<id>/abnahme/` und nennt die Pfade im Auftrag: den Vergleich der
Befundliste mit `review-stand.yaml` (`step4.diff`), den Diff der Fix-Commits ab `review-commit.txt` (`fix.diff`) und den gesamten Diff gegenüber
der Basis (`full.diff`, `origin/main` oder `--base <ref>`, bei gestapelten PRs der Branch darunter). `review-list` speichert den Review-Commit beim Anlegen von
`review-stand.yaml` mit; bei Code-PRs ohne Pflege-Lauf legt die Hauptsitzung beide Dateien selbst ab. PR-Text und Gate-Ergebnisse
kennt nur die Hauptsitzung (das Werkzeug ruft kein `gh` auf): sie liegen vorher als `pr-text.md` und `gates.txt` im selben Verzeichnis, sonst bricht der Befehl ab,
ebenso ohne `review-stand.yaml`, `review-commit.txt` oder Befundliste. Dann liest Agent `abnahme` (Skill `review-ablauf`) die Dateien selbst; sein Profil
darf das Projekt lesen, `runs/` eingeschlossen (`.claude/rechte.md`).

## Prüfung

Feste Checkliste `rules/abnahme.md`.

## Wer liest das Ergebnis

Ein Mensch gibt den Merge frei.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
