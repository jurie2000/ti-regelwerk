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

Eine neue Version entsteht nur durch einen Tag `v<version>`. Die Nummer hat
das Format `JJJJ.KW.N`: Jahr und ISO-Kalenderwoche der Veröffentlichung,
`N` zählt ab 0 innerhalb der Woche (z. B. `2026.49.0`). Die erste Version
`2026.12.0` stammt noch aus dem früheren Format `JJJJ.MM.N`.

- **Wöchentlich:** Jeden Montag um 04:00 UTC prüft `publish.yml`, ob sich
  `data/` oder `archive/` seit dem letzten Tag geändert hat. Wenn ja,
  veröffentlicht er den Stand von `main` als neue Version, setzt den Tag und
  hängt `ti-regelwerk-mcp.jar` an das Release. Ohne Änderung entsteht keine
  Version.
- **Von Hand:** Ein Start von `publish` unter Actions macht dasselbe sofort.
  Ein eigener Tag (z. B. `v2026.49.1` für eine dringende Korrektur)
  veröffentlicht genau diesen Stand.
- Ein Merge auf `main` veröffentlicht nichts. Eine veröffentlichte Version
  wird nie überschrieben: Ein Tag mit falschem Format, einer schon
  veröffentlichten oder einer älteren Nummer lässt den Workflow rot enden.
- Veröffentlicht wird nur ein Commit aus `main`. Ein Tag oder Hand-Start auf
  einem anderen Branch endet rot. Ergänzend in den Repo-Einstellungen: ein
  Tag-Ruleset für `v*` (Anlegen nur für Maintainer und GitHub Actions,
  Ändern und Löschen gesperrt) und für das Environment `github-pages` nur
  `main` und Tags `v*` zulassen.
- `version` und `date` in `data/meta.yaml` gelten nur für lokale Builds. Der
  Workflow setzt beide aus dem Tag und dem Tag der Veröffentlichung.

**Wenn `publish` rot endet:**

- Rot in `jar` oder `release`: Pages ist schon live. Im selben Lauf „Re-run
  failed jobs“ starten, keinen Tag von Hand setzen.
- Rot in `prepare` oder `build`: Nichts ist veröffentlicht. Ursache beheben
  und neu starten (Hand-Start oder Tag erneut pushen).
- Ein Tag, dessen Lauf abgebrochen wurde, ist nicht veröffentlicht. Der
  nächste Lauf meldet ihn als Warnung; den Lauf des Tags neu starten.

Ältere Versionen bleiben abrufbar.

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

Der MCP-Server nimmt bei jedem Start die neueste Version aus `versions.json`
und lädt sie einmal in den Cache (`~/.cache/ti-regelwerk/<version>/`). Eine
neue Version kommt also mit dem nächsten Start von selbst an, ein laufender
Server wechselt nicht. Mit `--version <v>` bleibt er auf einer festen
Version. Die JAR aktualisiert sich nicht selbst; eine neue braucht es nur,
wenn sich der Server geändert hat (Schritt 3 unten erneut ausführen).

## Als MCP-Server nutzen

Der Server läuft lokal (stdio) und liest eine veröffentlichte Version des
Regelwerks. Voraussetzung ist Java 21.

**Schnell per Prompt.** Diesen Text in Claude Code einfügen, er führt die
Schritte 1 bis 3 aus:

```text
Richte den MCP-Server ti-regelwerk für mich ein (Repo: github.com/jurie2000/ti-regelwerk):
1. Prüfe mit `java -version`, dass Java 21 oder neuer installiert ist. Sonst brich ab und sag mir das.
2. Klone das Repo nach ~/.ti-regelwerk/repo (existiert es schon: `git pull --ff-only`).
3. Lade `ti-regelwerk-mcp.jar` aus dem neuesten Release nach ~/.ti-regelwerk/
   (`gh release download --repo jurie2000/ti-regelwerk --pattern ti-regelwerk-mcp.jar --dir ~/.ti-regelwerk --clobber`).
   Gibt es kein Release, baue es im Klon mit `./gradlew :tooling:mcp:shadowJar` und kopiere
   tooling/mcp/build/libs/ti-regelwerk-mcp.jar nach ~/.ti-regelwerk/.
4. Binde den Server für alle Projekte ein:
   `claude mcp add --scope user ti-regelwerk -- java -jar ~/.ti-regelwerk/ti-regelwerk-mcp.jar`
   (den Pfad ausgeschrieben, ohne ~).
5. Kopiere den Ordner consumer/skills/ti-verstehen aus dem Klon nach ~/.claude/skills/.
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

**3. Optional den Skill einbinden.** Er sagt dem Agenten, wann er welches Tool
nutzt und wie er belegt antwortet: Ordner
[`consumer/skills/ti-verstehen`](consumer/skills/ti-verstehen/SKILL.md) nach
`.claude/skills/` (ein Projekt) oder `~/.claude/skills/` (alle Projekte)
kopieren.

## Lizenzen

Code: MIT (`LICENSE`). Daten in `data/`: CC BY 4.0 (`data/LICENSE`). Wer die
Daten nutzt, nennt dabei „ti-regelwerk“ und die verwendete Version
(z. B. `2026.12.0`).
