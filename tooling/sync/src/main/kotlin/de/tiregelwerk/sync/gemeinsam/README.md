# gemeinsam

Code, den mehrere Schritte nutzen.

- `umsetzung/`: Dateien und Status eines Laufs, Abruf, externe Programme, `agent-input`, `dry-run` (`Pipeline.kt`),
  `split`, `check-updates`.
- `pruefung/`: `RunCheck.kt` verteilt `check` auf die Prüfungen der Schritte und liest die Dateien.

Der Einstieg aller Befehle ist `Main.kt` im Ordner darüber.
