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

## Pflege

Änderungen an `data/` erfolgen nur per Pull Request und sind entweder `spec`
(die TI hat sich geändert) oder `korrektur` (wir hatten es falsch). Regeln
für Agenten stehen in `CLAUDE.md`. Dieses Gerüst enthält noch keine
Fachinhalte, nur Test-Fixtures.

Archivieren (5.5): `./gradlew :tooling:validate:archive` verschiebt abgelaufene
Stände nach `archive/`, `./gradlew :tooling:validate:archive --dry` listet nur
(`--dry-run` fängt Gradle selbst ab und führt nichts aus). `--today <JJJJ-MM-TT>`
setzt den Stichtag. Die Dateien werden neu serialisiert, Kommentare gehen
verloren. Monatlich öffnet `spec-sync.yml` bei Treffern einen PR mit Label `archiv`.

## Lizenzen

Code: MIT (`LICENSE`). Daten in `data/`: CC BY 4.0 (`data/LICENSE`). Wer die
Daten nutzt, nennt dabei „ti-regelwerk“ und die verwendete Version
(z. B. `2026.12.0`).
