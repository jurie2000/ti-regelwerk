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

| Eintragsart | Inhalt | Beispiel-ID (aus `rules/referenz/`) |
|---|---|---|
| Quelle | gematik-Dokument mit aufgelöster Version | `gemSpec_Beispiel` |
| Fakt | eine belegte Aussage mit Abschnitt und Fundstelle | `F-BSP-001` |
| Komponente | Gerät, Dienst oder Anwendung der TI | `beispielterminal` |
| Verbindung | wer mit wem über welches Protokoll spricht | `beispielterminal-beispielzugang` |
| Ablauf | Schritte eines Vorgangs in Reihenfolge | `karte-lesen` |
| Regel | Bedingung, Ausschluss oder Pflicht | `beispielterminal-ein-zugang` |

Jeder Modell-Eintrag nennt in `basedOn` die Fakten, auf denen er beruht, und
trägt einen Status: `bestätigt`, `plausibel`, `offen` oder `entfallen`.
Gültigkeit steht in `validFrom` und `validUntil`, frühere Stände bleiben unter
`previous:` erhalten. So sieht eine Regel aus:

```yaml
id: beispielterminal-ein-zugang
kind: constraint
summary: Ein Beispielterminal ist gleichzeitig nur mit einem Beispielzugang gepairt.
subjects: [beispielterminal, beispielzugang]
basedOn: [F-BSP-001]
status: bestätigt
validFrom: 2020-01-01
```

Mustereinträge aller Arten liegen in `rules/referenz/`, der genaue Aufbau in
`rules/daten.md`.

## Als MCP-Server nutzen

Der Server läuft lokal (stdio) und liest eine veröffentlichte Version des
Regelwerks. Voraussetzung ist Java 21.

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

**Tools**

| Tool | Wofür |
|---|---|
| `search` | Einträge finden, wenn die ID unbekannt ist (`query`, optional `kind`) |
| `get` | einen Eintrag holen; `include` ergänzt `facts`, `sources`, `history`, `description` |
| `get_flow` | einen Ablauf mit allen Schritten |
| `neighbors` | Verbindungen und Regeln einer Komponente |
| `changes_since` | Änderungen seit einer Version |

**Optionen** (an `args` anhängen)

| Option | Wirkung |
|---|---|
| `--version <v>` | feste Version statt der neuesten |
| `--data <pfad/ti.sqlite>` | lokale Datei statt Download |
| `--base-url <url>` | andere Adresse als GitHub Pages (auch `TI_REGELWERK_BASE_URL`) |

Heruntergeladene Daten liegen in `~/.cache/ti-regelwerk`
(änderbar mit `TI_REGELWERK_CACHE`).

## Wie die Pipeline aufgebaut ist

Inhalte kommen nur über einen **Pflege-Lauf** ins Regelwerk. Er startet in
Claude Code mit `/spec-sync <Auftrag>`, arbeitet die Schritte aus
`playbooks/spec-sync.yaml` ab und endet als Pull Request, den ein Mensch
mergt. Ein Lauf hat genau einen Modus: `neu` (Bereich aufnehmen), `spec`
(Quelle hat neue Version) oder `korrektur` (Fehler berichtigen).

```mermaid
flowchart LR
    A(["Auftrag<br/>/spec-sync"])
    P1["<b>1 · Quellen finden</b><br/>triage<br/>discover<br/>scope<br/>sources-check<br/>sections"]
    P2["<b>2 · Fakten gewinnen</b><br/>extract<br/>coverage<br/>locate<br/>verify"]
    P3["<b>3 · Vorschlag</b><br/>assign-ids<br/>propose<br/>validate<br/>pr"]
    P4["<b>4 · Review</b><br/>Gates<br/>Review<br/>Fix<br/>Nachprüfung<br/>Abnahme"]
    P5(["<b>5 · Merge</b><br/>Mensch"])
    P6["<b>6 · Veröffentlichung</b><br/>GitHub Pages"]
    A --> P1 --> P2 --> P3 --> P4 --> P5 --> P6

    classDef human fill:#FAECE7,stroke:#993C1D,color:#712B13
    class A,P5 human
```

| Phase | Schritt | Ausgeführt von |
|---|---|---|
| Quellen finden | `triage` | Skill `spec-sync-triage` |
| | `discover`, `scope`, `sources-check`, `sections` | Werkzeuge |
| Fakten gewinnen | `extract` | Agent `extractor` |
| | `coverage`, `locate` | Werkzeuge |
| | `verify` | Agent `gegenpruefer` |
| Vorschlag | `assign-ids`, `validate`, `pr` | Werkzeuge |
| | `propose` | Agent `bearbeiter` |
| Review | Gates | `./gradlew check`, Validator |
| | Review, Fix, Nachprüfung, Abnahme | Skill `review-ablauf` mit Agents `pruefer`, `bearbeiter`, `nachpruefer`, `abnahme` |
| Merge | | Mensch |
| Veröffentlichung | `publish` | GitHub Actions (`publish.yml`) |

Zwischenstände eines Laufs liegen in `runs/<lauf-id>/`, der Status jedes
Schritts in `runs/latest.json`.

```
/spec-sync Kartenterminal und Konnektor aufnehmen       # hält nach verify an
/spec-sync gemSpec_KT auf neue Version prüfen --stop-after pr
/spec-sync --stop-after abnahme                         # alle Quellen, bis zur Abnahme
```

### Automatisch auf GitHub

```mermaid
flowchart LR
    PRQ([Pull Request]) --> VAL[validate.yml<br/>Tests, Abdeckung, Benchmark, Validator]
    MAIN([Push auf main]) --> PUBW[publish.yml<br/>Site bauen, GitHub Pages]
    TAG([Tag v*]) --> REL[publish.yml<br/>MCP-JAR an Release]
    CRON([Zeitplan]) --> SYNC[spec-sync.yml<br/>Validator, Laufstatus, monatlich Archiv-PR]
    SYNC --> PUBW
```

## Aufbau des Repos

| Ordner | Inhalt |
|---|---|
| `data/` | das Regelwerk: `sources/`, `facts/`, `model/` (components, connections, flows, rules) |
| `archive/` | abgelaufene Stände |
| `schema/` | JSON Schemas je Eintragsart |
| `rules/` | Datenvertrag, Mustereinträge, Vokabular, Review- und Abnahmeregeln |
| `playbooks/` | Schritte des Pflege-Laufs |
| `tooling/` | Kotlin: `model`, `validate`, `build`, `mcp`, `sync`, `gates` |
| `.claude/` | Befehle, Skills und Agents der Pipeline |
| `consumer/` | Skill für Agents, die das Regelwerk nutzen |
| `docs/` | Konzepte |

Lokal prüfen: `./gradlew check`.

## Lizenzen

Code: MIT (`LICENSE`). Daten in `data/`: CC BY 4.0 (`data/LICENSE`). Wer die
Daten nutzt, nennt dabei „ti-regelwerk“ und die verwendete Version
(z. B. `2026.12.0`).
