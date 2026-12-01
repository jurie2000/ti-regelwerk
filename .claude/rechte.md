# Rechte der Agents

Einzige Stelle, an der die Rechte der Subagents beschrieben sind. Durchgesetzt werden sie vom Hook
`.claude/hooks/agent-guard.py` (`PROFILES`), getestet in `tooling/sync/src/test/kotlin/de/tiregelwerk/sync/AgentsTest.kt`.
Weichen ein Agent- oder Skill-Text und diese Datei voneinander ab, gilt diese Datei, weil der Hook sie durchsetzt.

Welche Werkzeuge ein Agent überhaupt bekommt, steht in `tools` im Frontmatter. Der Hook begrenzt Bash und die
Dateizugriffe; jeder Fehler im Hook blockiert.

## Für alle Profile

- Kein Netz, kein `git push`, kein `gh`, kein `curl`.
- Lesen nie in `.git/` oder `archive/`, Pfade werden aufgelöst (`..`, Symlinks).
- `Grep` und `Glob` nur mit `path`, nie die Projektwurzel selbst.
- Bash, wo erlaubt, nur als einzelner Aufruf ohne `| ; & < > $ ( ) \` und Zeilenumbruch; bei `git` zusätzlich ohne
  `{ } * ? [ ] ! #`. Mehrere Suchbegriffe heißt mehrere Aufrufe.
- Subagents können nicht nachfragen. Verlangt ein Text eine Rückfrage oder ein Werkzeug, das das Profil nicht erlaubt
  (z. B. `npm`, `npx`, `mvn`, `osv-scanner`, Netz-Scans), lässt der Agent den Schritt weg und nennt ihn in der Antwort
  als „nicht geprüft“.

## Profile

| Profil | Agents | Lesen | Schreiben | Bash |
|---|---|---|---|---|
| `extractor` | `extractor` | Projekt | `runs/<id>/candidates.yaml`, `runs/<id>/coverage.yaml` | nein |
| `gegenpruefer` | `gegenpruefer` | nur `runs/<id>/text/` | `runs/<id>/verified.yaml` | nein |
| `bearbeiter` | `bearbeiter` | Projekt | `data/`, `runs/<id>/proposal.md` | `./gradlew …`, Suche |
| `pruefer` | `pruefer` | Projekt | nichts | nein |
| `nachpruefer` | `nachpruefer` | Projekt | nichts | nein |
| `abnahme` | `abnahme` | Projekt | nichts | nein |
| `reviewer` | die sechs Fach-Reviewer | Projekt | nichts | Suche, `./gradlew` offline, lesendes `git` |

„Projekt“ heißt: alles unterhalb der Projektwurzel außer `.git/` und `archive/`.

**Suche** (`bearbeiter`, `reviewer`): `grep [-rnilcFEwHhs -A/-B/-C<n> --include=<muster>] <muster> <pfad>…`,
`ls [-la1R] <pfad>…`, `find <pfad> [-name|-iname <muster>] [-type f|d] [-maxdepth <n>]`. Pfade ohne `* ? [ ] { } ~`.

**`bearbeiter`**: dazu jeder einzelne Aufruf `./gradlew …` (z. B. `./gradlew check`, der Validator). Kein `git`; Branch,
Commit und PR macht das Werkzeug `pr`.

**`reviewer`**, dazu:
- `./gradlew <check|test|koverXmlReport|koverHtmlReport|koverVerify> --offline`, optional `--tests <Klasse>`, `-q`,
  `--console=plain`. Kein `npx`, `npm`, `mvn`, `osv-scanner` und keine anderen Tasks.
- `git diff|log|show|blame --no-ext-diff --no-textconv …` und `git merge-base|rev-parse|ls-files`, keine Optionen vor
  dem Unterbefehl, keine Shell-Expansion. Beispiel: `git diff --no-ext-diff --no-textconv origin/main...HEAD`.

## Fach-Reviewer

Die sechs Agents `security-`, `test-coverage-`, `clean-code-`, `architecture-`, `performance-` und
`observability-reviewer` mit ihren Skills und `/pr-review` stammen aus dem Paket `claude-review-skills` und bleiben
unverändert. Geändert sind nur der Name des Skills `appsec-review` (Claude Code hat einen eingebauten Skill
`security-review`) und das Frontmatter (Hook, `skills` als Liste). Darum nennen ihre Texte Befehle und Rückfragen, die
das Profil `reviewer` nicht erlaubt. Es gilt das Profil.

Sie ergänzen das Review dieses Repos, sie ersetzen es nicht:

- Sie laufen nur in Schritt 2 des Skills `review-ablauf` bei Code-PRs, gestartet über `pr-review`. Nicht proaktiv, nicht
  bei Daten-PRs (dort `pruefer`) und nicht im Pflege-Lauf.
- Ihre Befunde gehen nach `review/<pr>.yaml`. Merge-Kriterien sind `rules/review-code.md`, nicht die Entscheidung von
  `pr-review`.
- Die Hauptsitzung gibt jedem Fach-Reviewer im Auftrag den Abschnitt „Für alle Profile“ und das Profil `reviewer` mit.
