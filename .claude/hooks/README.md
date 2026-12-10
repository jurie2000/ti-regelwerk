# Hooks

Es gibt einen Hook: `agent-guard.py` (`PreToolUse` auf Bash, Write, Edit, NotebookEdit, Read, Grep, Glob). Ein Skript
enthält alle Regeln, aufgeteilt in Profile. Jeder Agent ruft es mit seinem Profil auf (`agent-guard.py <profil>`, im
Frontmatter der Agent-Datei in `.claude/agents/`). Die vollständigen Rechte stehen nur in `.claude/rechte.md`.

Für alle Profile: kein `git push`, kein `gh`, kein `curl`, kein Lesen in `.git/` und `archive/`. Einzige Ausnahme
`reviewer`: `git log -p`, `git show <rev>` und `git diff` ohne Pfad zeigen auch Änderungen in `archive/` (bewusste Grenze im
Hook). Netz- und MCP-Werkzeuge sperrt der Hook nicht; ob ein Agent sie hat, bestimmt `tools` im Frontmatter.

| Agent | Profil | Gesperrt (Kurzfassung) |
|---|---|---|
| `extractor` | `extractor` | Schreiben außer `runs/<id>/candidates.yaml` und `coverage.yaml`; Bash |
| `gegenpruefer` | `gegenpruefer` | Lesen außer `runs/<id>/text/` und `verify-input.yaml`; Schreiben außer `verified.yaml`; Bash |
| `lueckenpruefer` | `lueckenpruefer` | Lesen außer vier Dateien in `runs/<id>/`; Schreiben außer `selection-review.yaml`; Bash |
| `bearbeiter` | `bearbeiter` | Schreiben außer `data/` und `runs/<id>/proposal.md`; Bash außer Suche und `./gradlew check` / `:tooling:validate:run` (offline); `git` |
| `pruefer` | `pruefer` | Schreiben; Bash |
| `abnahme` | `abnahme` | Schreiben; Bash |
| mitgebrachte Review-Agents (`test-reviewer`, `architecture-reviewer`, `instructions-reviewer`) | `reviewer` | Schreiben; Bash außer Suche, `./gradlew` offline und lesendem `git`; Lesen zusätzlich `~/.claude/review-pakete/` (nur Read, Grep, Glob) |

Die Review-Agents liegen außerhalb des Repos und tragen den Hook nicht selbst. Darum ruft `.claude/settings.json` ihn
mit `agent-guard.py --nach-agent` für jeden Tool-Aufruf auf (auch Hauptsitzung und Repo-Agents): Steht der Agent in
`REVIEW_AGENTS` (Konstante im Hook), gilt Profil `reviewer`, sonst wird nichts geprüft. Die Repo-Agents prüft ihr eigener
Aufruf.

Exit 0 erlaubt, Exit 2 blockiert (Meldung auf stderr geht an den Agent). Fehler beim Auswerten der Eingabe oder der
Prüfung blockieren ebenfalls (Exit 2). Startet der Hook gar nicht (Python fehlt, Syntaxfehler, nicht lesbare stdin),
endet er mit einem anderen Exit-Code als 2, und der Aufruf läuft weiter; `preflight` fängt das vor dem Lauf ab.

- Tests: `AgentsTest.kt` (Verhalten des Hooks, Spalten Schreiben/Bash gegen `rechte.md`), `AgentFilesTest.kt`
  (Frontmatter der Agents und `settings.json` rufen den Hook mit dem richtigen Profil auf, Profile in `rechte.md` = Profile
  im Hook), `PreflightTest.kt` (`preflight`: Hook vorhanden, Agent-Aufrufe richtig).
- `preflight` (Befehl von `:tooling:sync:run`, kein Hook) läuft in `prepare` und vor `propose`. Es prüft, dass der Hook
  mit den erwarteten Profilen antwortet und `disableAllHooks` nirgends gesetzt ist (Absatz **preflight** in `README.md`).

Die Kurzfassung oben ist eine Übersicht. Weicht sie von `rechte.md` ab, gilt `rechte.md`. Neuer Agent oder Profil: Zeile
hier ergänzen.
