# Vorbereitung

Stellt sicher, dass ein Lauf sicher starten kann, bevor ein Agent arbeitet. Hier wird nichts Fachliches gelesen oder
geändert. Alles macht das Script, kein LLM: Es sind feste Befehle und eindeutige Vergleiche.

**Eingabe:** Auftrag aus dem Command
**Ausgabe:** Lauf-ID, eigener Arbeitsordner (Worktree), `runs/<id>/state.json`

Aufruf im Haupt-Checkout:

```
./gradlew -q :tooling:sync:run --args="prepare --auftrag '<Auftrag>'"
```

## Ablauf

1. `origin/main` holen.
2. Prüfen, dass der Werkzeug-Code im Haupt-Checkout `origin/main` entspricht, denn er führt `prepare` aus.
3. Lauf-ID aus der Uhrzeit (UTC) erzeugen.
4. Worktree ohne Branch neben dem Haupt-Checkout anlegen: `<repo>-sync-<Lauf-ID>`.
5. Startprüfung (`preflight`) im Worktree. Alle Probleme werden gesammelt gemeldet, je mit Abhilfe.
6. Nur wenn sie besteht: Laufstatus anlegen, Schritt `triage` auf `running`.
7. Lauf-ID und Worktree ausgeben. Die Hauptsitzung setzt beides in alle folgenden Aufrufe ein.

Schlägt 1 bis 4 fehl, entsteht nichts. Schlägt 5 fehl, bleibt der Worktree ohne Laufstatus stehen.

## Umsetzung: `umsetzung/Prepare.kt`

| Was passiert | Wozu | Funktion |
|---|---|---|
| Ablauf 1 bis 7 | Reihenfolge der Vorbereitung | `run` |
| Werkzeug-Code gegen `origin/main` vergleichen | Kein veralteter oder geänderter Code prüft den Lauf | `requireCurrentTooling` |
| Lauf-ID erzeugen | Jeder Lauf hat eigene Ordner und Dateien | `runId` |
| Worktree anlegen | Der Lauf ändert deine Dateien nicht | `createWorktree` |
| `state.json` anlegen | Status je Schritt wird nachvollziehbar | `createState` |

## Prüfung: `pruefung/`

`preflight` ändert nichts außer `git fetch`. Es läuft in `prepare` und noch einmal vor `propose`. `Preflight.kt`
(`run`) ruft die drei Prüfungen auf und meldet alle Probleme gesammelt. Die git-Aufrufe liegen in `Git.kt`.

### `Preflight.kt`: Wo läuft der Lauf?

| Was geprüft wird | Wogegen es schützt | Funktion |
|---|---|---|
| Ordner ist die Wurzel eines Worktrees, nicht der Haupt-Checkout | Der Lauf ändert deine eigenen Dateien | `checkouts` |

### `WorktreeCheck.kt`: Ist der Arbeitsordner sauber und aktuell?

| Was geprüft wird | Wogegen es schützt | Funktion |
|---|---|---|
| Stand ist `origin/main`, keine Änderungen | Abgleich gegen veraltete oder halbfertige Daten | `standProblems` |
| `data`, `schema`, `rules`, `playbooks`, `tooling`, `.claude` vorhanden | Kaputter Checkout | `folderProblems` |
| `runs`, `review`, `.herdr` stehen in `.gitignore` | Arbeitsdateien werden mitcommittet | `ignoreProblems` |

### `MainCheckoutCheck.kt`: Wirken die freigegebenen Regeln?

| Was geprüft wird | Wogegen es schützt | Funktion |
|---|---|---|
| Sitzung läuft im Haupt-Checkout | Agents und Hook kämen von woanders | `sessionProblems` |
| `.claude/` und `playbooks/` in beiden Ordnern gleich | Es wirken andere Regeln als die freigegebenen | `sharedProblems` |
| Nichts Unversioniertes dort im Haupt-Checkout | Ungeprüfte Agents oder Regeln wirken mit | `untrackedProblems` |
| Hooks nicht abgeschaltet (`disableAllHooks`) | Die Rechte-Sperre ist aus | `settingsProblems` |

### `HookCheck.kt`: Sperrt der Hook richtig?

| Was geprüft wird | Wogegen es schützt | Funktion |
|---|---|---|
| Agents rufen den Hook auf, Testaufrufe erlauben und sperren richtig | Die Sperre fehlt oder sperrt falsch | `hookProblems`, `probeProblem` |

## Wer liest das Ergebnis

Alle folgenden Schritte arbeiten in diesem Worktree.

Wann der Lauf anhält: `vorbereitung` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
