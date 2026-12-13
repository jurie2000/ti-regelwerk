# ablauf

Dieser Ordner enthält unter anderem die Befehle, die über einen einzelnen Schritt hinausgehen. Sie bereiten die Eingabe für die
Agents vor (`agent-input`), teilen die Arbeit in Pakete und führen die Pakete der Reihe nach durch `extract` und `verify`
(`PackageLoop`), spielen die ganze Pipeline mit festen Dateien durch (`dry-run`) und leiten den Befehl `check` an die
Prüfung des jeweiligen Schritts weiter.

- `umsetzung/`: `agent-input`, `dry-run` (`Pipeline.kt`), `split`, `check-updates`.
- `pruefung/`: `RunCheck.kt` verteilt den Befehl `check` auf die Prüfungen der Schritte.

## Trockenlauf

`dry-run --run <id> --fixtures <ordner> --root <repo>` spielt alle Schritte mit Dateien aus `<ordner>/llm` durch; `gh` ist
gesperrt, es entsteht nur ein lokaler Branch. Die Schritte nach `pr` gehen denselben Weg wie der echte Lauf:

- `pr` liest die PR-URL aus `llm/pr.yaml` (`url:`) und trägt sie in `state.json` ein.
- `review` ruft `agent-input` für den `pruefer` auf (Basis ist der Commit vor dem Daten-Commit, `origin/main` gibt es
  nicht), nimmt `llm/review-answer.yaml` als Antwort des `pruefer` (im echten Lauf schreibt er sie selbst nach `runs/<Lauf-ID>/review-answer.yaml`) und führt `check --step review` und `review-list` aus.
  Eine ungültige Antwort lässt den Schritt scheitern. Die Befundliste liegt unter `review/<pr>.yaml`.
- `fix` ersetzt sie durch `llm/review-fix.yaml` und vergleicht mit dem Stand vor dem Fix.

`review-list` überschreibt nichts, und `review` bricht ab, wenn `review/` schon Dateien enthält. Ein zweiter Trockenlauf
braucht deshalb ein frisches Repo (`--root`): `discover` lehnt eine schon aufgenommene Quelle ab, `pr` den vorhandenen
Branch; `review/` ist in `.gitignore`.

Der Einstieg aller Befehle ist `Main.kt` im Ordner darüber.
