# ti-regelwerk

Die Telematikinfrastruktur (TI) als **belegtes, versioniertes Regelwerk**.
Jede Aussage führt auf eine gematik-Quelle mit Version und Abrufdatum zurück.
Das Repo ist nur Informationsquelle: Darstellung und Vereinfachung übernehmen
andere Projekte, die eine Version des Regelwerks einbinden.

## Aufbau

Quelle der Wahrheit sind YAML-Dateien in `data/` (Quellen, Fakten, Modell aus
Komponenten, Verbindungen, Abläufen und Regeln), Entfallenes liegt in
`archive/`. `schema/` enthält die JSON Schemas als Vertrag nach außen,
`tooling/` die Kotlin-Module `model`, `validate`, `build` und `mcp`.
SQLite und JSON entstehen beim Build in `site/` und werden nie eingecheckt.

## Nutzung

Der Build veröffentlicht je Version eine statische API auf GitHub Pages
(`v/<version>/ti.sqlite`, `index.json`, `api/…`, `changes.json`). KI-Agenten
nutzen einen lokalen MCP-Server (stdio), der diese Daten liest. Lokal gilt:
`./gradlew check` führt alle Prüfungen aus. Voraussetzung ist JDK 21.

## MCP-Server und Skill

Das JAR `ti-regelwerk-mcp.jar` hängt an den GitHub Releases (Tag `v*`). Bis
zum ersten Release baut `./gradlew :tooling:mcp:shadowJar` es lokal nach
`tooling/mcp/build/libs/ti-regelwerk-mcp.jar`. Einbindung in Claude Code:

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

Optionen (an `args` anhängen): `--data <pfad/ti.sqlite>` liest lokal statt von
Pages, `--version <v>` wählt eine Version (sonst die neueste), `--base-url <url>`
ersetzt die Pages-Adresse (auch `TI_REGELWERK_BASE_URL`). Heruntergeladene
Daten liegen in `~/.cache/ti-regelwerk` (`TI_REGELWERK_CACHE` ändert das).

Der Skill [`consumer/skills/ti-verstehen/SKILL.md`](consumer/skills/ti-verstehen/SKILL.md)
erklärt einem Agenten, wann er welches Tool nutzt und wie er belegt antwortet.
Einbinden: den Ordner `consumer/skills/ti-verstehen` nach `.claude/skills/`
kopieren (Projekt) oder nach `~/.claude/skills/` (alle Projekte).

## So funktioniert das Regelwerk

Jede Aussage im Regelwerk hängt an einer Kette, die bis zur gematik-Quelle
zurückführt:

```
Modell-Eintrag ──basedOn──► Fakt ──source──► Quelle
(Komponente, Verbindung,    (eine Aussage,    (gematik-Dokument mit
 Ablauf, Regel)              eigene Worte,     Version, Abrufdatum,
                             Fundstelle)       Hash, Fristen)
```

- **Quellen** (`data/sources/`) sind gematik-Dokumente mit aufgelöster
  Version, nie `latest`. Jede Quelle hat ein festes Fakten-Kürzel
  (`factPrefix`).
- **Fakten** (`data/facts/`) sind einzelne, ohne Kontext verständliche
  Aussagen mit Abschnitt und optional genauer Fundstelle (`locator`): Seite,
  Anforderungs-ID, Link.
- **Modell** (`data/model/`) ist das, was Konsumenten nutzen: Komponenten,
  erlaubte Verbindungen, Abläufe mit Schritten und Regeln. Jeder Eintrag und
  jeder Ablaufschritt nennt in `basedOn` die Fakten, auf denen er beruht.
- **Status:** `bestätigt` (ein Fakt trägt die Aussage direkt), `plausibel`,
  `offen`, `entfallen`.
- **Zeit:** Jeder Eintrag gilt von `validFrom` bis `validUntil`. Ändert sich
  die TI (`spec`), wandert der alte Stand nach `previous:` in derselben
  Datei, die ID bleibt. War etwas falsch verstanden (`korrektur`), wird es
  direkt berichtigt. Nach 24 Monaten wandert Abgelaufenes nach `archive/`.
- **Prüfung:** Der Validator stellt sicher, dass jede Kette vollständig ist,
  jeder Verweis existiert und die Texte den Regeln für LLM-Tauglichkeit
  folgen. Geplant: ein Datenlint mit festem Vokabular und Textformeln
  (`rules/`), damit alle Themen gleich aufgebaut sind.
- **Ausgabe:** Der Build macht daraus je Version `ti.sqlite`, eine JSON-API,
  `changes.json` und `llms.txt` auf GitHub Pages. Der MCP-Server und andere
  Projekte (z. B. der TI Visualizer) lesen eine feste Version.

## Pflege-Ablauf (geplant)

Neue oder geänderte Inhalte kommen nur über einen Lauf des Playbooks
`playbooks/spec-sync.yaml`. Ein Lauf endet immer als Pull Request, den ein
Mensch abnimmt.

```mermaid
flowchart TD
    A([Auslöser: Auftrag oder Zeitplan]) --> T[triage<br/>Modus neu, spec, korrektur]
    T --> D[discover<br/>Dokumente aus gematik-Katalog]
    D --> S[scope<br/>betroffene IDs]
    S --> C[sources-check<br/>Version, Hash, Allowlist]
    C --> X[sections<br/>Text in Abschnitte]
    X --> E[extract<br/>Fakt-Kandidaten]
    E --> V[verify<br/>Fundstelle, Gegenprüfung, Gegenfragen]
    V --> P[propose<br/>Entwurf in data/]
    P --> PR[pr<br/>Branch, PR, Prüfbericht]
    PR --> G[Gates<br/>Tests, Lint, Datenlint]
    G -- rot --> P
    G --> R[Review, 1 Runde<br/>alle Sichten]
    R --> F[Fix<br/>alle Befunde]
    F --> N[Nachprüfung<br/>keine neuen Befunde]
    N --> AB[Abnahme<br/>feste Checkliste]
    AB -- abgelehnt --> F
    AB --> J([Mensch: Prüfbericht abhaken, mergen])
    J --> PUB[publish<br/>GitHub Pages]
    PUB --> U([MCP-Server, Visualizer])

    classDef tool fill:#E1F5EE,stroke:#0F6E56,color:#085041
    classDef agent fill:#EEEDFE,stroke:#534AB7,color:#3C3489
    classDef human fill:#FAECE7,stroke:#993C1D,color:#712B13
    class D,S,C,X,PR,G,N,PUB tool
    class T,E,V,P,R,F,AB agent
    class J human
```

Grün = festes Werkzeug (Kotlin, ohne LLM), lila = LLM bzw. Agent,
orange = Mensch.

| Schritt | Wer | Was passiert |
|---|---|---|
| `triage` | Skill, Sonnet | Auftrag in Modus, Bereich und Stichworte übersetzen |
| `discover` | Werkzeug + Auswahl | Katalog möglicher Dokumente aus Spezifikationsübersicht, Fachportal und Produkttypsteckbriefen; das LLM wählt nur daraus |
| `scope` | Werkzeug | Quellen und Einträge finden, die über `basedOn` betroffen sind |
| `sources-check` | Werkzeug | Quellen abrufen (nur gematik-Domains), Version auflösen, Hash vergleichen |
| `sections` | Werkzeug | Dokument in Abschnitte mit Inhaltsverzeichnis zerlegen |
| `extract` | Agent `extractor`, Sonnet | passende Abschnitte lesen, Fakt-Kandidaten mit Prüfzitat schreiben |
| `verify` | Werkzeug `locate` + Agent `gegenpruefer`, Opus | Zitat an der Fundstelle finden, Link bauen; unabhängig gegenprüfen, Ausnahmen suchen, Gegenfragen stellen |
| `propose` | Agent `bearbeiter`, Opus | belegte Kandidaten mit `data/` abgleichen und als Entwurf einarbeiten |
| `pr` | Werkzeug | Branch, Pull Request, Prüfbericht mit Link je Fakt |
| Gates | Werkzeug | Tests, Lint, Validator, Datenlint, Benchmark |
| Review | Agent `pruefer`, Opus | eine Runde, alle Sichten (Tests, Performance, Clean Code, Sicherheit bzw. Belege, Einheitlichkeit, Vollständigkeit) |
| Fix | Agent `bearbeiter` bzw. `umsetzer` | alle Befunde beheben, egal welche Schwere |
| Nachprüfung | Gates + Agent `nachpruefer`, Sonnet | prüft nur, ob jeder Befund umgesetzt ist, keine neuen Befunde |
| Abnahme | Agent `abnahme`, Opus | feste Checkliste, inkl. vollständigem Prüfbericht |
| Merge | Mensch | Prüfbericht abhaken, mergen |

Jeder Schritt meldet seinen Status über `run-state` an `runs/latest.json`,
das auf Pages veröffentlicht wird.

**Warum diese Modelle:** Sonnet dort, wo viel Text gelesen oder nach klarer
Liste geprüft wird (`triage`, `extract`, `nachpruefer`). Opus dort, wo
geurteilt wird (`verify`, `propose`, Review, Abnahme). Der `gegenpruefer`
nutzt bewusst ein anderes Modell als der `extractor`, damit beide nicht
dieselben Fehler machen. Er liest nur die zitierten Abschnitte, deshalb
bleiben die Kosten klein.

## Pflege

Änderungen an `data/` erfolgen nur per Pull Request und sind entweder `spec`
(die TI hat sich geändert) oder `korrektur` (wir hatten es falsch). Regeln
für Agenten stehen in `CLAUDE.md`. Dieses Gerüst enthält noch keine
Fachinhalte, nur Test-Fixtures. Der Pflege-Ablauf oben ist geplant, im Repo
liegt bisher nur sein Gerüst (`playbooks/spec-sync.yaml`, `spec-sync.yml`).

Archivieren (5.5): `./gradlew :tooling:validate:archive` verschiebt abgelaufene
Stände nach `archive/`, `./gradlew :tooling:validate:archive --dry` listet nur
(`--dry-run` fängt Gradle selbst ab und führt nichts aus). `--today <JJJJ-MM-TT>`
setzt den Stichtag. Die Dateien werden neu serialisiert, Kommentare gehen
verloren. Monatlich öffnet `spec-sync.yml` bei Treffern einen PR mit Label `archiv`.

## Lizenzen

Code: MIT (`LICENSE`). Daten in `data/`: CC BY 4.0 (`data/LICENSE`). Wer die
Daten nutzt, nennt dabei „ti-regelwerk“ und die verwendete Version
(z. B. `2026.12.0`).
