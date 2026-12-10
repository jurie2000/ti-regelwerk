# Hooks

Verzeichnis der Hooks dieses Repos. Die Rechte je Profil stehen nur in `.claude/rechte.md`, nicht hier.

| Hook | Ereignis | Eingehängt in | Aufruf |
|---|---|---|---|
| `agent-guard.py` | `PreToolUse` (Bash, Write, Edit, NotebookEdit, Read, Grep, Glob) | `hooks:` im Frontmatter von `.claude/agents/{extractor,gegenpruefer,lueckenpruefer,bearbeiter,pruefer,abnahme}.md` | `agent-guard.py <profil>`, Profil = Name des Agents |
| `agent-guard.py` | `PreToolUse` (wie oben) | `.claude/settings.json` | `agent-guard.py --nach-agent`: Profil `reviewer` für Agents aus `REVIEW_AGENTS` (`agent-guard.py:52`), sonst erlaubt. Die Repo-Agents der Zeile darüber prüft ihr eigener Hook. |

`agent-guard.py` liest das Hook-JSON von stdin. Exit 0 erlaubt, Exit 2 blockiert (Meldung auf stderr geht an den Agent).
Fehler beim Auswerten der Eingabe oder der Prüfung blockieren ebenfalls (Exit 2). Startet der Hook gar nicht (Python
fehlt, Syntaxfehler, nicht lesbare stdin), endet er mit einem anderen Exit-Code als 2, und der Aufruf läuft weiter;
`preflight` fängt das vor dem Lauf ab.

- Profile und Rechte: nur in `.claude/rechte.md`.
- Tests: `AgentsTest.kt` (Verhalten des Hooks, Spalten Schreiben/Bash gegen `rechte.md`), `AgentFilesTest.kt`
  (Frontmatter der Agents und `settings.json` rufen den Hook mit dem richtigen Profil auf, Profile in `rechte.md` = Profile
  im Hook), `PreflightTest.kt` (`preflight`: Hook vorhanden, Agent-Aufrufe richtig).
- `preflight` (Befehl von `:tooling:sync:run`, kein Hook) läuft in `prepare` und vor `propose`. Es prüft, dass der Hook
  mit den erwarteten Profilen antwortet und `disableAllHooks` nirgends gesetzt ist (Absatz **preflight** in `README.md`).

Neuer Hook: Zeile in die Tabelle eintragen, Test ergänzen.
