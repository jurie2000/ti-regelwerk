# Vorbereitung

Stellt sicher, dass ein Lauf sicher starten kann, bevor ein Agent arbeitet. Hier wird nichts Fachliches gelesen oder
geändert. Alles macht das Script, kein LLM: Es sind feste Befehle und eindeutige Vergleiche.

**Eingabe:** Auftragsdatei aus `klaeren` (ohne Datei: `spec` über alle Quellen)
**Ausgabe:** Lauf-ID, eigener Arbeitsordner (Worktree), `runs/<id>/auftrag.yaml`, `runs/<id>/state.json`

Aufruf im Haupt-Checkout:

```
./gradlew -q :tooling:sync:run --args="prepare --auftrag-datei runs/auftrag-entwurf.yaml"
```

## Ablauf

1. `origin/main` holen.
2. Prüfen, dass der Werkzeug-Code im Haupt-Checkout `origin/main` entspricht, denn er führt `prepare` aus.
3. Lauf-ID aus der Uhrzeit (UTC) erzeugen.
4. Worktree ohne Branch neben dem Haupt-Checkout anlegen: `<repo>-sync-<Lauf-ID>`.
5. Startprüfung (`preflight`) im Worktree. Alle Probleme werden gesammelt gemeldet, je mit Abhilfe.
6. Nur wenn sie besteht: den Auftrag nach `runs/<id>/auftrag.yaml` im Worktree kopieren und gegen `data/` prüfen. Alle Meldungen
   kommen gesammelt.
7. Nur wenn auch das besteht: Laufstatus anlegen, Schritt `discover` auf `running`. Die Kurzform des Auftrags (`<Modus> <Kennungen>`
   oder `<Modus> <Bereich>`, höchstens 500 Zeichen) steht in `state.json`.
8. Lauf-ID und Worktree ausgeben. Die Hauptsitzung setzt beides in alle folgenden Aufrufe ein.

Vor Schritt 1 prüft `prepare`, dass es im Haupt-Checkout läuft und die Auftragsdatei existiert. Bis einschließlich 4 entsteht bei
einem Fehler nichts. Schlägt 5, 6 oder 7 fehl, entfernt `prepare` den Worktree wieder (`git worktree remove --force`, er enthält nur Neues dieses Aufrufs) und sagt das in der Meldung. Gelingt das Entfernen nicht, bleibt er ohne Laufstatus stehen und die Meldung nennt ihn samt Befehl. Der nächste Aufruf legt einen neuen an.

## Umsetzung: `umsetzung/Prepare.kt`

| Was passiert | Wozu | Funktion |
|---|---|---|
| Ablauf 1 bis 8 | Reihenfolge der Vorbereitung | `run` |
| Aufruf kommt aus dem Haupt-Checkout | Kein Code aus einem alten Worktree | `mainCheckout` |
| `origin/main` holen | Vergleich gegen den aktuellen Stand | `fetch` |
| Werkzeug-Code gegen `origin/main` vergleichen | Kein veralteter oder geänderter Code prüft den Lauf | `requireCurrentTooling` |
| Lauf-ID erzeugen | Jeder Lauf hat eigene Ordner und Dateien | `runId` |
| Worktree anlegen | Der Lauf ändert deine Dateien nicht | `createWorktree` |
| Jeder Fehler nach dem Anlegen entfernt den Worktree wieder, sonst nennt die Meldung ihn samt Befehl | Kein Worktree ohne Laufstatus bleibt unbemerkt stehen | `withCleanup` |
| Auftrag übernehmen, prüfen, Kurzform bilden | Der Auftrag aus `klaeren` ist die einzige Deutung, danach deutet niemand mehr | `takeOver`, `summary` |
| `state.json` anlegen | Status je Schritt wird nachvollziehbar | `run` |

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
| Sitzung läuft im Haupt-Checkout (`--session`, sonst `CLAUDE_PROJECT_DIR`; ohne beides ungeprüft) | Agents und Hook kämen von woanders | `sessionProblems` |
| `.claude/` und `playbooks/` in beiden Ordnern gleich | Es wirken andere Regeln als die freigegebenen | `sharedProblems` |
| Nichts Unversioniertes dort im Haupt-Checkout (außer `.DS_Store`, `settings*.json` und registrierten, vorhandenen Worktrees unter `.claude/worktrees/`) | Ungeprüfte Agents oder Regeln wirken mit | `untrackedProblems` |
| Hooks nicht abgeschaltet (`disableAllHooks`) | Die Rechte-Sperre ist aus | `settingsProblems` |

### `HookCheck.kt`: Sperrt der Hook richtig?

| Was geprüft wird | Wogegen es schützt | Funktion |
|---|---|---|
| `extractor`, `gegenpruefer`, `bearbeiter`, `pruefer`, `abnahme` rufen den Hook auf, Testaufrufe erlauben und sperren richtig | Die Sperre fehlt oder sperrt falsch | `problems`, `probeProblem` |

### `gemeinsam/pruefung/AuftragCheck.kt`: Passt der Auftrag zu `data/`?

Der Auftrag aus `klaeren` wird hier nur geprüft, nicht neu gedeutet. Alle Meldungen kommen gesammelt. `check --step discover`
ruft dieselbe Prüfung auf. Eine Rückfrage gibt es hier nicht mehr: Was unklar war, hat `klaeren` mit dir geklärt.

| Was geprüft wird | Wogegen es schützt | Funktion |
|---|---|---|
| `mode` ist `neu`, `spec` oder `korrektur`, die Listenfelder sind Listen, `area` ist gesetzt | Kaputte oder unvollständige Datei | `auftrag` |
| `ids` gibt es nur bei `korrektur`, mindestens eine, jede in `data/` | Tippfehler oder eine Kennung, die es nicht gibt | `ids` |
| Die Quelle jedes Fakts und jede Quellen-Kennung steht in `sourceHints` | Der Lauf sucht an der falschen Stelle | `ids` |
| Drei bis zehn `keywords`, bei `spec` ohne Quelle keine | Zu enge oder zu breite Suche | `keywords` |
| Bei `korrektur` jedes Stichwort mit mindestens vier Zeichen | Kurze Kürzel (`KT`, `TLS`) treffen fast jede Anforderung und holen fremde Quellen in den Scope | `keywords` |
| Bei `spec` und `korrektur` trifft jeder Dokumentname eine Quelle in `data/` | Ein erfundener Name lässt den Lauf still leer laufen | `hints` |
| Bei `neu` steht keine genannte Quelle schon in `data/` | `neu` für etwas, das schon da ist, meint `spec` | `hints` |

Bei `neu` wird der Dokumentname sonst nicht gegen `data/` geprüft, denn die Quelle ist neu. Dort fangen der Katalog aus `discover` und
der `lueckenpruefer` falsche Namen ab. Ob die Stichworte fachlich passen, prüft kein Script, das hat `klaeren` mit dir bestätigt.

## Wer liest das Ergebnis

`discover` und `scope` suchen mit `keywords` und `sourceHints` per Teilstring. Alle folgenden Schritte arbeiten in diesem Worktree.

Wann der Lauf anhält: `vorbereitung` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
