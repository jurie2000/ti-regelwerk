# ti-regelwerk

Eine **strukturierte Übersicht der Telematikinfrastruktur (TI)** im
Regelformat, gebaut für KI-Agenten. Jede Aussage ist kurz, eigenständig
verständlich und führt auf ein gematik-Dokument mit Version zurück.
Agents greifen über einen **MCP-Server** darauf zu, andere Projekte über
eine statische API je Version.

## Was das Repo liefert

```mermaid
flowchart LR
    Q["<b>Quelle</b><br/>gematik-Dokument<br/>Version, Hash"]
    F["<b>Fakt</b><br/>eine Aussage<br/>mit Fundstelle"]
    M["<b>Modell der TI</b><br/>Komponenten, Verbindungen<br/>Abläufe, Regeln"]
    O["<b>Ausgabe je Version</b><br/>ti.sqlite, JSON-API<br/>changes.json, llms.txt"]
    N["<b>Nutzer</b><br/>MCP-Server für Agents<br/>andere Projekte"]
    Q -- source --> F -- basedOn --> M -- Build --> O --> N
```

## Versionen und wo sie liegen

Jede Version hat eine Nummer im Format `JJJJ.KW.N` (Jahr, Kalenderwoche,
laufende Nummer, z. B. `2026.49.0`). Eine neue Version entsteht jeden
Montag, wenn sich seit der letzten Version etwas an den Daten geändert hat,
oder sofort durch einen Tag `v<version>`. Ein Merge auf `main` allein
veröffentlicht nichts. Ältere Versionen bleiben abrufbar und werden nie
überschrieben.

Alles liegt unter <https://jurie2000.github.io/ti-regelwerk/>:

| Datei | Inhalt |
|---|---|
| `versions.json` | alle Versionen und die neueste |
| `latest/…` | immer die neueste Version |
| `v/<version>/…` | eine feste Version |
| `…/index.json` | Übersicht aller Einträge |
| `…/api/<art>/<id>.json` | ein Eintrag (`components`, `connections`, `flows`, `rules`, `facts`, `sources`) |
| `…/changes.json` | Änderungen zur Vorversion |
| `…/ti.sqlite` | alles als SQLite-Datenbank |
| `llms.txt` | Einstieg für Sprachmodelle |

Der MCP-Server nimmt beim Start die neueste Version und lädt sie einmal in
den Cache. Eine neue Version kommt beim nächsten Start an. Mit
`--version <v>` bleibt er auf einer festen Version.

## Als MCP-Server nutzen

Der Server läuft lokal (stdio) und liest eine veröffentlichte Version des
Regelwerks. Voraussetzung ist Java 25.

**Schnell per Prompt.** Diesen Text in Claude Code einfügen, er führt die
Schritte 1 bis 3 aus:

```text
Richte den MCP-Server ti-regelwerk für mich ein (Repo: github.com/jurie2000/ti-regelwerk):
1. Prüfe mit `java -version`, dass Java 25 oder neuer installiert ist. Sonst brich ab und sag mir das.
2. Klone das Repo nach ~/.ti-regelwerk/repo (existiert es schon: `git pull --ff-only`).
3. Lade `ti-regelwerk-mcp.jar` aus dem neuesten Release nach ~/.ti-regelwerk/
   (`gh release download --repo jurie2000/ti-regelwerk --pattern ti-regelwerk-mcp.jar --dir ~/.ti-regelwerk --clobber`).
   Gibt es kein Release, baue es im Klon mit `./gradlew :tooling:mcp:shadowJar` und kopiere
   tooling/mcp/build/libs/ti-regelwerk-mcp.jar nach ~/.ti-regelwerk/.
4. Binde den Server für alle Projekte ein:
   `claude mcp add --scope user ti-regelwerk -- java -jar ~/.ti-regelwerk/ti-regelwerk-mcp.jar`
   (den Pfad ausgeschrieben, ohne ~).
5. Kopiere die Ordner consumer/skills/ti-verstehen und consumer/skills/ti-luecke-melden aus dem Klon nach ~/.claude/skills/.
6. Prüfe mit `claude mcp list`, dass ti-regelwerk verbunden ist, und nenne mir das Ergebnis.
```

Danach Claude Code neu starten. Von Hand geht es so:

**1. JAR holen.** `ti-regelwerk-mcp.jar` hängt an jedem GitHub Release
(Tag `v*`). Alternativ selbst bauen:

```
./gradlew :tooling:mcp:shadowJar
# → tooling/mcp/build/libs/ti-regelwerk-mcp.jar
```

**2. In Claude Code einbinden.**

```
claude mcp add ti-regelwerk -- java -jar /pfad/zu/ti-regelwerk-mcp.jar
```

Oder als `.mcp.json` im Projekt:

```json
{
  "mcpServers": {
    "ti-regelwerk": {
      "command": "java",
      "args": ["-jar", "/pfad/zu/ti-regelwerk-mcp.jar"]
    }
  }
}
```

**3. Optional die Skills einbinden.** `ti-verstehen` sagt dem Agenten, wann er
welches Tool nutzt und wie er belegt antwortet. Jede Antwort beginnt mit einer
Zeile `Ergebnis: …`, die zeigt, ob das Regelwerk die Frage belegt, nur teilweise
oder gar nicht beantwortet. `ti-luecke-melden` schreibt aus einer unbeantworteten
Frage einen Issue-Text für dieses öffentliche Repo. Er zeigt Text und `gh`-Befehl und
führt nichts ohne deine Bestätigung aus. Wer ihn nicht in jedem Projekt will,
kopiert ihn nur nach `.claude/skills/` des Projekts. Die Ordner
[`consumer/skills/ti-verstehen`](consumer/skills/ti-verstehen/SKILL.md) und
[`consumer/skills/ti-luecke-melden`](consumer/skills/ti-luecke-melden/SKILL.md) nach
`.claude/skills/` (ein Projekt) oder `~/.claude/skills/` (alle Projekte)
kopieren.

## Pflege-Werkzeuge

Aufruf: `./gradlew -q :tooling:sync:run --args="<befehl> --run <id>"`, im Pflege-Lauf mit
`-p <wt>` und `--root <wt>`.

### Ausgaben der Agent-Schritte prüfen

`check --run <id> --step <discover|extract|verify>` liest die Dateien des
Schritts und endet mit Exit 1 und einer Meldung je Zeile. Fehlt eine
Eingabedatei (auch `coverage.yaml`, ebenso beim Befehl `coverage`), meldet er
`Datei fehlt: <datei>` mit Exit 3.

| Schritt | Dateien | Prüfung |
|---|---|---|
| `discover` | `auftrag.yaml`, `selection.yaml` (falls vorhanden) | `mode`, Listenfelder, Kennungen, Stichworte und Dokumentnamen gegen `data/`, `url` je Auswahl |
| `extract` | `candidates.yaml`, `coverage.yaml` | Pflichtfelder als Text, eindeutige IDs, Datenlint auf `statement` |
| `verify` | `verified.yaml` | ein Urteil je Kandidat, `verdict`, `reason`, `suggestedStatement`, `questions.class`, Datenlint auf der übernommenen Aussage |

Alle drei verlangen gültiges YAML mit genau einem nicht leeren Dokument ohne
doppelte Schlüssel. `scope`,
`coverage` und `assign-ids` führen die passende Prüfung selbst aus
(`assign-ids` duldet dabei fehlende Urteile, `check` meldet sie). Der
Datenlint nimmt `rules/vocabulary.yaml` (Wortschatz, Schlüsselwörter,
Anfänge, Punkt am Ende, höchstens 300 Zeichen).

### Lauf nach Quellen teilen

`split --run <id> --to <neue-id> --sources <quelle,quelle>` legt einen neuen
Lauf an, der nur diese Quellen enthält. Der alte Lauf bleibt unverändert,
Kandidaten- und Fakt-IDs bleiben gleich. Für zwei Daten-PRs zweimal aufrufen,
am besten vor `propose`. Nicht übernommen werden Laufstatus,
`coverage-result.yaml`, `proposal.md`, Berichte und `data/`: den Status legt
`run-state` neu an, `coverage` läuft erneut. Die Liste `entries` in
`scope.yaml` bleibt vollständig.

### Fakt-IDs in Befundlisten

Bei Daten-PRs (außer `archiv`) meldet der Validator eine Fakt-ID im Feld `ort`
eines offenen Befunds, die es in `data/facts/` nicht gibt.

## Pflege-Lauf: Werkzeuge vor den Agents

Der Befehl `/spec-sync` klärt zuerst einen vagen Auftrag (siehe
[Auftrag klären](tooling/sync/src/main/kotlin/de/tiregelwerk/sync/klaeren/README.md))
und pflegt die Daten dann in einem eigenen Git-Worktree, den
`prepare` anlegt (siehe
[Vorbereitung](tooling/sync/src/main/kotlin/de/tiregelwerk/sync/vorbereitung/README.md)).
Zwei Werkzeuge prüfen den Lauf und bauen die Eingaben der Agents. `/spec-sync`
ruft sie selbst auf, dazu `check` (siehe „Pflege-Werkzeuge“). Von Hand, mit dem
absoluten Worktree-Pfad `<wt>`:

```
./gradlew -p <wt> -q :tooling:sync:run --args="preflight --root <wt>"
./gradlew -p <wt> -q :tooling:sync:run --args="agent-input --run <id> --agent <name> --root <wt>"
```

**`preflight`** läuft in `prepare` und noch einmal vor `propose`. Es
prüft: `<wt>` ist die Wurzel eines Worktrees (nicht der Haupt-Checkout), steht
nach `git fetch` auf `origin/main`, hat keine Änderungen und alle Ordner,
`runs/`, `review/` und `.herdr/` sind ignoriert, die Sitzung läuft im
Haupt-Checkout (`--session <pfad>`, sonst `CLAUDE_PROJECT_DIR`; ohne beides
ungeprüft), die versionierten Dateien in `.claude/` und `playbooks/` gleichen
dort dem Worktree (von dort kommen Agents und Hook), dort liegen keine
unversionierten Dateien (außer `.DS_Store` und `settings*.json`),
`disableAllHooks` steht weder in `.claude/settings.json`,
`.claude/settings.local.json` noch `~/.claude/settings.json`, und der Hook
antwortet mit den erwarteten Profilen. Andere Einstellungsquellen (z. B.
verwaltete Richtlinien) prüft es nicht. Bei Abweichungen endet es mit Exit 1
und nennt jede samt Abhilfe. Es ändert nichts außer dem Fetch.

**`agent-input`** gibt den Auftragstext für `extractor`, `gegenpruefer`,
`bearbeiter`, `pruefer` oder `abnahme` aus (Lauf-ID und
Worktree-Pfad) und schreibt die Eingabedatei:

| Agent | Voraussetzung | Eingabedatei unter `runs/<id>/` | Zusätzlich im Auftrag |
|---|---|---|---|
| `extractor` | `auftrag.yaml`, `sections` | `extract-input.yaml`: Abschnitte, deren Titel oder Anforderungstitel ein Stichwort enthält | Pfade der Quellen und Abschnitte (Vorauswahl) |
| `gegenpruefer` | `locate` | `verify-input.yaml`: Kandidaten mit Fundstelle, ohne `note` und `confidence` | Pfad der Datei |
| `bearbeiter` | `auftrag.yaml` | keine | Modus |
| `pruefer` | `state.json` mit PR, geänderte Dateien in `data/` | `review-input.yaml` (`--base <ref>`, Standard `origin/main`) | Pfad der Datei |
| `abnahme` | `review-stand.yaml`, `review-commit.txt`, `review/<pr>.yaml`, `abnahme/pr-text.md`, `abnahme/gates.txt` | `abnahme/step4.diff`, `abnahme/fix.diff`, `abnahme/full.diff` (`--base <ref>`, siehe `pruefer`) | PR, Basis, Stand und alle Pfade |

## Quellen auf Änderungen prüfen

`check-updates` vergleicht ohne KI und ohne `auftrag.yaml` die Quellen aus
`data/sources/` und die Einstiegsseiten aus `rules/discover.yaml` mit dem
zuletzt gesehenen Katalog:

```
./gradlew -q :tooling:sync:run --args="check-updates"
```

| Fund | Bedeutung |
|---|---|
| neue Version | die Dokumentseite einer erfassten Quelle nennt eine andere höchste Version |
| geändert | der Inhalt unter der erfassten URL hat einen anderen Hash |
| neues Dokument | Dokument oder Release-Paket fehlt im Vergleichsstand |
| entfallen | steht im Vergleichsstand, wird nicht mehr gelistet (nichts wird gelöscht) |
| unklar | Abruf fehlgeschlagen oder Version nicht auflösbar |

Die Ausgabe liegt unter `runs/check-updates/`: `report.yaml`, `summary.md`,
`catalog.yaml` (aktueller Katalog) und bei Funden `issue.md`. Ist eine
Einstiegsseite nicht abrufbar oder listet sie nichts, bricht der Befehl ab
(Exit-Code 3).

**Vergleichsstand:** `monitoring/catalog.yaml` (nur URL, Dokumenttyp, Titel,
ggf. Version). Fehlt die Datei, legt der Befehl sie an und meldet keine neuen
oder entfallenen Dokumente. Eine vorhandene Datei ändert er nie. Neuer Stand:
`runs/check-updates/catalog.yaml` dorthin kopieren und per PR übernehmen.

**Wochenlauf:** Der Workflow `spec-sync` führt den Befehl montags und per
Hand-Start aus. Neue Funde kommen in das offene Issue mit Label
`check-updates` (sonst entsteht eines), schon gemeldete nicht noch einmal,
auch nicht nach dem Schließen. Ausnahme `unklar`: Diese Funde gelten nur als
gemeldet, solange ihr Issue offen ist. Ohne neue Funde passiert nichts. Der Bericht
hängt als Artefakt `check-updates` am Lauf. Ein Pflege-Lauf wird nicht
automatisch gestartet, `data/` bleibt unverändert.

**Roter Lauf:** Im Log den fehlgeschlagenen Schritt öffnen. Bei einer nicht
abrufbaren oder leeren Einstiegsseite nennt die Meldung die URL: Seite im
Browser prüfen, bei vorübergehender Störung den Lauf neu starten, bei
geändertem Seitenaufbau ein Issue anlegen. Ein roter Lauf sagt nichts darüber,
ob sich Quellen geändert haben.

## Mitwirken

Ablauf je PR und wie du deine eigene Review-Pipeline einbindest: `CONTRIBUTING.md`.

## Lizenzen

Code: MIT (`LICENSE`). Daten in `data/`: CC BY 4.0 (`data/LICENSE`). Wer die
Daten nutzt, nennt dabei „ti-regelwerk“ und die verwendete Version
(z. B. `2026.12.0`).
