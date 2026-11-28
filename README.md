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

## Pflege

Änderungen an `data/` erfolgen nur per Pull Request und sind entweder `spec`
(die TI hat sich geändert) oder `korrektur` (wir hatten es falsch). Regeln
für Agenten stehen in `CLAUDE.md`. Dieses Gerüst enthält noch keine
Fachinhalte, nur Test-Fixtures.

## Lizenzen

Code: MIT (`LICENSE`). Daten in `data/`: CC BY 4.0 (`data/LICENSE`). Wer die
Daten nutzt, nennt dabei „ti-regelwerk“ und die verwendete Version
(z. B. `2026.12.0`).
