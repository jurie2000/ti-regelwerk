# 7 validate

Hier wird der Entwurf in `data/` technisch geprüft, bevor er in einen Pull Request geht. Die Hauptsitzung führt
`./gradlew check` und den Validator aus. Sie prüfen Aufbau, Pflichtfelder, Verweise, Status und Begriffe. Der Schritt
sagt nichts darüber, ob der Inhalt fachlich stimmt. Das klärt die Review.

**Eingabe:** `data/` im Worktree
**Ausgabe:** Meldungen

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Die Hauptsitzung führt die Gates selbst aus. Kein Code in `tooling/sync`.

## Prüfung

`./gradlew check` und der Validator aus `tooling/validate`.

## Wer liest das Ergebnis

`pr`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
