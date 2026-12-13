# 11 abnahme

Das ist die letzte Prüfung, bevor ein Mensch den Pull Request freigibt. Ein Agent hakt eine feste Liste ab: Sind alle
Befunde der Review behoben oder begründet widerlegt, und sind die Gates grün? Er sucht dabei nichts Neues, sondern
entscheidet nur „abgenommen“ oder „abgelehnt“, mit den offenen Punkten. Gemergt wird erst danach, und nur von einem
Menschen.

**Eingabe:** `abnahme/pr-text.md` und `abnahme/gates.txt` (von `pr-text` und `gates`, bei Hand-Fällen von der Hauptsitzung), `review/<pr>.yaml` (nur lokal), `review-stand.yaml`,
`review-commit.txt`
**Ausgabe:** `abnahme/step4.diff`, `abnahme/fix.diff`, `abnahme/full.diff`; abgenommen oder abgelehnt mit Punkten

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Die Diffs sind zu groß, um sie als Text in den Auftrag zu legen.

1. `gates` führt die Gates für HEAD aus und schreibt `abnahme/gates.txt` (`umsetzung/GatesFile.kt`); im Pflege-Lauf baut `pr-text`
   (`pr/umsetzung/PrText.kt`) `abnahme/pr-text.md`. Bei den Hand-Fällen legt die Hauptsitzung den PR-Text selbst ab (das Werkzeug ruft kein
   `gh` auf). Beide sind nicht leer; die erste Zeile von `gates.txt` nennt den Stand HEAD (mindestens die ersten 7 Zeichen von
   `git rev-parse HEAD`), damit keine Ergebnisse von vor dem Fix in die Abnahme gelangen. Im Pflege-Lauf legt `review-list` den Review-Commit
   als `review-commit.txt` mit `review-stand.yaml` ab. Bei Code-PRs und Daten ohne Pflege-Lauf gilt die Lauf-ID `review-<pr>`: `review-init --pr <pr>` legt
   `runs/review-<pr>/`, `review-stand.yaml` (Kopie der Befundliste, Kopf `pr:` als Zahl) und `review-commit.txt` (voller Hash, eine Zeile) nach dem
   Schreiben der Befundliste und vor dem Fix an.
2. `agent-input --agent abnahme` (`ablauf/umsetzung/AgentInput.kt`, `umsetzung/AbnahmeInput.kt`) bricht mit Datei und Abhilfe ab, wenn
   `review-stand.yaml`, `review-commit.txt`, die Befundliste, `pr-text.md` oder `gates.txt` fehlen oder leer sind, wenn die Liste ein
   anderes `pr` trägt, wenn `review-commit.txt` kein Vorfahre von HEAD ist oder `gates.txt` einen anderen Stand nennt. Sonst löscht es
   alte Diffs und schreibt sie neu nach `runs/<id>/abnahme/` (erst, wenn alle drei gelungen sind) und nennt die Pfade im Auftrag:
   den Vergleich der Befundliste mit `review-stand.yaml` (`step4.diff`), den Diff der Fix-Commits ab `review-commit.txt` (`fix.diff`) und
   den gesamten Diff gegenüber der Basis (`full.diff`, `origin/main` oder `--base <ref>`, bei gestapelten PRs der Branch darunter).
3. Agent `abnahme` (Skill `review-ablauf`) liest die Dateien selbst; sein Profil darf das Projekt lesen, `runs/` eingeschlossen
   (`.claude/rechte.md`), und bleibt unverändert.

## Prüfung

Feste Checkliste `rules/abnahme.md`.

## Wer liest das Ergebnis

Ein Mensch gibt den Merge frei.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
