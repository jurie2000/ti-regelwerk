---
name: performance-review
description: Prüft Code, Pull Requests und ganze Projekte auf Performance- und Skalierungsprobleme und liefert priorisierte Findings mit Fix als Code und einem Vorschlag, wie sich der Effekt messen lässt. Bewertet N+1-Abfragen, unbegrenzte Datenmengen, fehlende Indizes, Overfetching, algorithmische Komplexität, blockierendes I/O, Pools, Caching, Speicherlecks und Payload-Größen und wendet zusätzliche Regeln für Spring Boot/JPA, Kotlin, React und TypeScript an. Verwende diesen Skill immer, wenn Code langsam ist, skalieren soll, Datenbankzugriffe, Listen-Endpunkte, Exporte, Batch-Jobs, Rendering oder Bundle-Größe geprüft werden sollen, auch wenn nicht ausdrücklich „Performance“ gesagt wird, und wenn Begriffe wie N+1, Lazy Loading, Fetch Join, EntityGraph, open-in-view, Pagination, Index, Query-Plan, Connection Pool, HikariCP, Caching, Memory Leak, Re-Render, useMemo, Virtualisierung, Code-Splitting oder Core Web Vitals fallen. Nicht für Mikro-Optimierungen ohne Anlass und nicht für Lasttests gegen laufende Systeme.
---

# Performance Review

Finde Stellen, an denen der Code mit wachsenden Daten- oder Nutzerzahlen spürbar langsamer wird oder Ressourcen verschwendet. Arbeite den Ablauf in `references/playbook.md` Schritt für Schritt ab; dieses Dokument legt Umfang, Regeln, Bewertung und Report fest.

## Grundsätze

- **Wachstum vor Mikro-Optimierung.** Gesucht wird, was mit Datenmenge oder Last schlechter wird (N+1, unbegrenzte Listen, quadratische Schleifen, blockierte Threads). Mikro-Optimierungen ohne Messung sind kein Finding; sie widersprechen R-03 im Clean-Code-Skill.
- **Hot Paths zuerst.** Häufig aufgerufene Endpunkte, Startseiten, Listen und Suchen, Batch-Jobs und Exporte haben Vorrang vor selten genutzten Admin-Funktionen.
- **Belegbar bleiben.** Jedes Finding nennt die Stelle und die Annahme zur Datenmenge („bei 10 000 Patienten pro Praxis …“). Wo Messdaten vorliegen (Profiler, Query-Logs, Lighthouse, Metriken), werden sie genutzt.
- **Messen statt raten.** Jedes Finding enthält einen Vorschlag, wie sich Problem und Verbesserung messen lassen.

## 1. Prüfumfang festlegen

- **Pull Request:** geänderte Abfragen, Entities und Mappings, Schleifen über Daten, neue Endpunkte, externe Aufrufe, Caches, Frontend-Komponenten mit Listen oder Datenabruf, neue Abhängigkeiten im Frontend.
- **Projekt:** zuerst die Hot Paths (Playbook Phase 1), dann der Rest.
- **Fundstellen** als `Pfad:Zeile`.

## 2. Stack erkennen und Regeln laden

| Datei | Regeln | Laden wenn |
|---|---|---|
| `references/playbook.md` | Ablauf und Performance-Fragen | immer |
| `references/allgemein.md` | P-01 bis P-12 | immer |
| `references/spring-boot.md` | PSB-01 bis PSB-07 | `spring-boot` im Build |
| `references/kotlin.md` | PKT-01 bis PKT-06 | `.kt`-Dateien oder Kotlin-Plugin |
| `references/react.md` | PRE-01 bis PRE-08 | `react` in `package.json` |
| `references/typescript.md` | PTS-01 bis PTS-06 | `tsconfig.json` |
| `assets/report-vorlage.md` | Report | immer |

## 3. Vorhandene Messdaten und Konventionen

Suche nach Performance-Budgets (`size-limit`, `bundlesize`, Lighthouse-CI-Konfiguration), Benchmarks (JMH, `vitest bench`), Lasttest-Skripten (Gatling, k6), dokumentierten Mengengerüsten und Metrik-Dashboards im Repo. Nenne sie im Report-Kopf, sonst „keine gefunden“. Fehlen Mengenangaben, triff eine plausible Annahme und kennzeichne sie.

## 4. Bewerten

Gleiche Regel + gleiche Ursache an mehreren Stellen = **ein Finding**.

**Schweregrad pro Finding:**
- *Hoch:* Aufwand wächst ohne Obergrenze mit Datenmenge oder Nutzerzahl auf einem Hot Path (N+1 in Listen-Endpunkt, Abfrage ohne Limit, Export komplett im Speicher, quadratische Schleife über Fachdaten); blockierter Event-Loop oder Request-Thread durch lange Operationen; Speicherleck in langlebigen Komponenten.
- *Mittel:* deutlicher Mehraufwand bei realistischen Mengen, aber begrenzt (fehlender Index bei mittelgroßen Tabellen, Overfetching großer Entities, sequenzielle unabhängige Aufrufe, große Bundles); Hoch-Fall abseits der Hot Paths.
- *Niedrig:* Verbesserungen mit kleinem Effekt oder für seltene Pfade.

**Status pro Regel:** ✅ 0 Verstöße · 🟡 1–2 Verstöße, keiner Hoch · 🔴 ≥ 3 Verstöße oder mindestens einer Hoch · – nicht anwendbar · ❔ nicht prüfbar (z. B. Schema oder Datenmengen unbekannt).

**Erfüllungsgrad pro Bereich** = (✅ + 0,5 × 🟡) / Regeln ohne „–“ und „❔“, auf ganze Prozent gerundet.

## 5. Findings formulieren

Jedes Finding enthält:
- Schlüssel `Regel-ID · Pfad · Symbol`
- Fundstelle(n) und kurzen Codeausschnitt
- **Wachstumsverhalten** in einem Satz („eine Abfrage pro Rezept, also n + 1 Abfragen pro Seite“) mit Mengenannahme
- **Fix als Code** im Stil des Projekts
- **Messvorschlag**: womit sich Vorher/Nachher prüfen lässt (Hibernate-Statistik oder Query-Zähler im Test, `EXPLAIN ANALYZE`, JFR/Async-Profiler, React Profiler, Lighthouse, Bundle-Analyzer)

Sortierung: Schweregrad, dann Hot Path vor übrigen, dann Bereich (Allgemein, Spring Boot, Kotlin, React, TypeScript), dann Regel-ID, dann Pfad. Die ersten 10 Findings ausführlich, weitere als Kurzliste.

## 6. Report

Erstelle den Report exakt nach `assets/report-vorlage.md` und beantworte die Performance-Fragen aus dem Playbook knapp und mit Codebezug.
