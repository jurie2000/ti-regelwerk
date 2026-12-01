# ti-regelwerk

Eine **strukturierte Übersicht der Telematikinfrastruktur (TI)** im
Regelformat, gebaut für KI-Agenten. Jede Aussage ist kurz, eigenständig
verständlich und führt auf ein gematik-Dokument mit Version zurück.
Agents greifen über einen **MCP-Server** darauf zu, andere Projekte über
eine statische API je Version.

## Was das Repo liefert

```mermaid
flowchart LR
    subgraph Q[Quellen]
        S1[gematik-Dokument<br/>mit Version, Abrufdatum, Hash]
    end
    subgraph F[Fakten]
        F1[eine Aussage je Fakt<br/>eigene Worte, Fundstelle]
    end
    subgraph M[Modell der TI]
        K[Komponenten]
        V[Verbindungen]
        A[Abläufe mit Schritten]
        R[Regeln]
    end
    subgraph O[Ausgabe je Version]
        DB[(ti.sqlite)]
        API[JSON-API<br/>index.json, api/…]
        CH[changes.json]
        LL[llms.txt]
    end
    subgraph N[Nutzer]
        MCP[MCP-Server<br/>für KI-Agenten]
        VIS[andere Projekte<br/>z. B. TI Visualizer]
    end
    S1 -- source --> F1
    F1 -- basedOn --> K & V & A & R
    K & V & A & R --> DB & API & CH & LL
    DB --> MCP
    API --> VIS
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
    AU([Auftrag]) --> T

    subgraph P1[1 · Quellen finden]
        direction TB
        T[triage<br/>Modus, Bereich] --> D[discover<br/>Katalog gematik]
        D --> SC[scope<br/>betroffene IDs]
        SC --> C[sources-check<br/>Abruf, Version, Hash]
        C --> X[sections<br/>Abschnitte, Anforderungen]
    end

    subgraph P2[2 · Fakten gewinnen]
        direction TB
        E[extract<br/>Fakt-Kandidaten] --> CV[coverage<br/>alle Anforderungen erfasst]
        CV --> L[locate<br/>Zitat, Fundstelle, Link]
        L --> VE[verify<br/>Gegenprüfung]
    end

    subgraph P3[3 · Vorschlag]
        direction TB
        I[assign-ids<br/>stabile Fakt-IDs] --> PR0[propose<br/>Entwurf in data/]
        PR0 --> VA[validate<br/>Tests, Validator]
        VA --> PR[pr<br/>PR mit Prüfbericht]
    end

    subgraph P4[4 · Review]
        direction TB
        G[Gates] --> RV[Review<br/>eine Runde]
        RV --> FX[Fix<br/>alle Befunde]
        FX --> NP[Nachprüfung]
        NP --> AB[Abnahme<br/>Checkliste]
    end

    subgraph P5[5 · Veröffentlichung]
        direction TB
        J([Merge<br/>Mensch]) --> PUB[publish<br/>GitHub Pages]
        PUB --> U([MCP-Server<br/>Projekte])
    end

    X --> E
    VE --> I
    PR --> G
    AB --> J

    classDef tool fill:#E1F5EE,stroke:#0F6E56,color:#085041
    classDef agent fill:#EEEDFE,stroke:#534AB7,color:#3C3489
    classDef human fill:#FAECE7,stroke:#993C1D,color:#712B13
    class D,SC,C,X,CV,L,I,VA,PR,G,PUB tool
    class T,E,VE,PR0,RV,FX,NP,AB agent
    class AU,J,U human
```

Grün = Kotlin-Werkzeug (`tooling/sync`), lila = KI-Agent, orange = Mensch
bzw. Nutzer.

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
