# ablauf

Dieser Ordner enthält unter anderem die Befehle, die über einen einzelnen Schritt hinausgehen. Sie bereiten die Eingabe für die
Agents vor (`agent-input`), teilen die Arbeit in Pakete und führen die Pakete der Reihe nach durch `extract` und `verify`
(`PackageLoop`), spielen die ganze Pipeline mit festen Dateien durch (`dry-run`) und leiten den Befehl `check` an die
Prüfung des jeweiligen Schritts weiter.

- `umsetzung/`: `agent-input`, `dry-run` (`Pipeline.kt`), `split`, `check-updates`.
- `pruefung/`: `RunCheck.kt` verteilt den Befehl `check` auf die Prüfungen der Schritte.

Der Einstieg aller Befehle ist `Main.kt` im Ordner darüber.
