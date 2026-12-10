# 7 validate

Hier wird der Entwurf in `data/` technisch geprüft, bevor er in einen Pull Request geht. Die Hauptsitzung führt
`./gradlew check` und den Validator mit `--base origin/main` aus. Sie prüfen Aufbau, Pflichtfelder, Verweise, Status und Begriffe;
der PR-Modus prüft zusätzlich `revision`, `previous` und `lastChange.type` gegen `origin/main`, auch für neue, noch nicht committete Dateien. So fällt ein Fehler hier auf und nicht erst im offenen PR. Der Schritt
sagt nichts darüber, ob der Inhalt fachlich stimmt. Das klärt die Review.

**Eingabe:** `data/` im Worktree
**Ausgabe:** Meldungen

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Die Hauptsitzung führt die Gates selbst aus. Kein Code in `tooling/sync`.

## Prüfung

`./gradlew check` und der Validator aus `tooling/validate` (`./gradlew :tooling:validate:run --args=". --base origin/main"`).
`check` führt `SearchRealDataTest` gegen `data/` aus, ein geänderter Entwurf löst ihn neu aus. Der Trockenlauf (`Pipeline`) ruft dieselbe
Funktion `findings` ohne Gradle auf. Den PR-Modus nutzt er nur mit gesetztem `base` (so im `PipelineTest`, nicht über das CLI `dry-run`).

## Wer liest das Ergebnis

`pr`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
