# Playbook: Ablauf eines Performance-Reviews

Arbeite die Phasen in dieser Reihenfolge ab. Jede Phase beantwortet feste **Performance-Fragen (PF)**; die Antworten landen im Report-Abschnitt „Antworten auf die Performance-Fragen“.

## Phase 1 – Hot Paths und Mengengerüst

1. Hot Paths bestimmen: Listen- und Such-Endpunkte, Startseite und Dashboards, häufig genutzte Formulare, Batch-Jobs, Exporte und Importe, Message-Listener mit hohem Durchsatz.
2. Mengengerüst ermitteln oder annehmen: Datensätze pro Tabelle bzw. Mandant, gleichzeitige Nutzende, Nachrichten pro Minute.

- **PF-1** Welche Pfade sind performancekritisch, und mit welchen Datenmengen ist zu rechnen?

## Phase 2 – Datenzugriff

Für jeden Hot Path: Wie viele Abfragen entstehen pro Aufruf, wie viele Zeilen und Spalten werden geladen, gibt es Indizes für Filter und Sortierung?

- **PF-2** Entstehen Abfragen in Schleifen (N+1), direkt oder über Lazy Loading?
- **PF-3** Sind alle Listen begrenzt (Pagination, Limit), und werden nur benötigte Daten geladen?
- **PF-4** Gibt es für neue oder geänderte Abfragen passende Indizes?

## Phase 3 – Algorithmen und Datenstrukturen

- **PF-5** Gibt es verschachtelte Schleifen oder Suchen in Listen, die bei realistischen Mengen quadratisch werden?

## Phase 4 – I/O und Nebenläufigkeit

- **PF-6** Blockieren lange Operationen Request-Threads, den Event-Loop oder Coroutine-Dispatcher?
- **PF-7** Werden unabhängige externe Aufrufe unnötig nacheinander ausgeführt, und werden Clients und Verbindungen wiederverwendet?

## Phase 5 – Caching

- **PF-8** Werden teure, wiederholte Lesezugriffe gecacht, und sind Caches begrenzt und invalidierbar?

## Phase 6 – Speicher und Ressourcen

- **PF-9** Gibt es Stellen, die große Datenmengen komplett in den Speicher laden, oder Ressourcen, die nicht freigegeben werden?

## Phase 7 – Frontend

- **PF-10** Rendern Komponenten unnötig oft, und sind lange Listen virtualisiert?
- **PF-11** Ist das ausgelieferte Bundle angemessen groß und nach Routen aufgeteilt, und gibt es Request-Wasserfälle?

## Phase 8 – Stack-spezifische Regeln

Prüfe die geladenen Stack-Regeln (PSB, PKT, PRE, PTS). Melde ein Problem nur einmal, unter der spezifischsten Regel.

## Phase 9 – Messbarkeit und Report

1. Für jedes Finding einen Messvorschlag ergänzen.
2. Findings bilden, bewerten, sortieren (SKILL.md, Abschnitte 4 und 5).
3. Maßnahmenplan: **Sofort** (Hoch auf Hot Paths), **Als Nächstes** (Mittel), **Absichern** (Query-Zähler in Tests, Performance-Budgets, Lighthouse-CI, Metriken).

- **PF-12** Ist Performance messbar abgesichert (Tests, Budgets, Metriken), damit Rückschritte auffallen?
