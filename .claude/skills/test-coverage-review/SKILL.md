---
name: test-coverage-review
description: Prüft Code, Pull Requests und ganze Projekte auf Testbarkeit, Testabdeckung und Testqualität und liefert konkrete, priorisierte Verbesserungen mit Beispieltests. Klärt allgemeine Testfragen (Line- und Branch-Coverage, Edge Cases, Fehlerpfade, Testpyramide, Unit-, Integrations-, Contract- und E2E-Tests, Mocking, Flaky Tests) und wendet zusätzliche Regeln für Spring Boot, Kotlin, React und TypeScript an. Verwende diesen Skill immer, wenn Tests, Testabdeckung, Coverage-Reports (JaCoCo, Kover, lcov, Istanbul, v8), Testbarkeit, fehlende Tests, Edge Cases, Teststrategie oder Testqualität bewertet, geprüft oder verbessert werden sollen, auch wenn nicht ausdrücklich „Review“ gesagt wird, und wenn Begriffe wie JUnit, MockK, Mockito, Kotest, @SpringBootTest, Testcontainers, Jest, Vitest, React Testing Library, MSW, Playwright oder Cypress fallen. Nicht für allgemeine Clean-Code-Reviews ohne Testbezug (dafür clean-code-review) und nicht für das Schreiben neuer Features.
---

# Test Coverage Review

Bewerte, wie gut ein Projekt getestet ist und wie leicht es sich testen lässt. Arbeite den Ablauf in `references/playbook.md` Schritt für Schritt ab; dieses Dokument legt Umfang, Regeln, Bewertung und Report fest.

## 1. Prüfumfang festlegen

- **Pull Request:** Geprüft werden die im Diff hinzugefügten oder geänderten Produktivcode-Zeilen und die dazugehörigen Tests. Frage bei jeder geänderten Methode: Gibt es einen Test, der die Änderung abdeckt, und schlägt er fehl, wenn die Änderung kaputtgeht?
- **Projekt oder Ordner:** Geprüft wird alles, mit Fokus auf Fachlogik (Services, Domäne, Hooks, Utils) vor Glue-Code.
- **Fundstellen** immer als `Pfad:Zeile`. Fehlende Tests werden am Produktivcode verortet (`Pfad:Zeile` der ungetesteten Methode bzw. Komponente).

## 2. Stack erkennen und Regeln laden

| Datei | Regeln | Laden wenn |
|---|---|---|
| `references/playbook.md` | Ablauf und Testfragen | immer |
| `references/allgemein.md` | A-01 bis A-12 | immer |
| `references/spring-boot.md` | SB-01 bis SB-10 | `spring-boot` in `build.gradle(.kts)`/`pom.xml` |
| `references/kotlin.md` | KT-01 bis KT-09 | `.kt`-Dateien oder Kotlin-Plugin im Build |
| `references/react.md` | RE-01 bis RE-11 | `react` in `package.json` |
| `references/typescript.md` | TS-01 bis TS-08 | `tsconfig.json` oder `.ts`/`.tsx`-Dateien |
| `assets/report-vorlage.md` | Report | immer |

Lade nur die zutreffenden Stack-Dateien. Ein Kotlin-Spring-Boot-Backend mit React-TS-Frontend lädt alle vier.

## 3. Projektkonventionen ermitteln

Suche nach Coverage-Schwellen und Testkonfiguration, z. B. JaCoCo-`violationRules`, Kover-`verify { rule { … } }`, `coverageThreshold` in `jest.config.*`, `coverage.thresholds` in `vitest.config.*`, `sonar-project.properties`, `pitest`/`stryker.conf.*`, sowie Ausschlüsse (`excludes`). Gefundene Werte ersetzen die Standardschwellen in `references/allgemein.md` (A-01). Nenne die Quellen im Report-Kopf, sonst „keine gefunden“.

## 4. Coverage-Daten nutzen

1. Suche vorhandene Reports: `build/reports/jacoco/**/jacocoTestReport.xml`, `build/reports/kover/report.xml`, `target/site/jacoco/jacoco.xml`, `coverage/lcov.info`, `coverage/coverage-summary.json`, `coverage/coverage-final.json`.
2. Gibt es keine und darfst du Befehle ausführen, schlage den passenden Befehl vor bzw. führe ihn aus, wenn die Person zugestimmt hat (`./gradlew test jacocoTestReport` oder `koverXmlReport`, `mvn verify`, `npx vitest run --coverage`, `npx jest --coverage`).
3. Ohne Reports schätze die Abdeckung statisch (Zuordnung Produktivklasse → Testklasse, getestete öffentliche Methoden, abgedeckte Verzweigungen) und kennzeichne alle Zahlen als **Schätzung**.

Coverage-Zahlen sind ein Indiz, kein Qualitätsbeweis. Hohe Line-Coverage ohne aussagekräftige Assertions zählt als Verstoß gegen A-07.

## 5. Bewerten

- Ein **Vorkommen** ist eine Stelle, die eine Regel verletzt (ungetestete Methode, fehlender Edge Case, Test ohne Assertion …). Gleiche Regel + gleiche Ursache an mehreren Stellen = **ein Finding** mit allen Fundstellen.
- Ein Vorkommen ist kein Verstoß, wenn eine **Ausnahme** der Regel oder eine Projektkonvention greift.

**Schweregrad pro Finding:**
- *Hoch:* ungetestete Fachlogik mit Geld-, Sicherheits-, Datenschutz- oder Datenverlust-Bezug; ungetesteter Fehlerpfad, der Daten verändert; Tests, die nichts prüfen, aber grün sind; Coverage ≥ 20 Prozentpunkte unter Schwelle.
- *Mittel:* fehlende Edge Cases in Fachlogik; flaky-anfällige Tests; Coverage 10 bis 19 Prozentpunkte unter Schwelle; falsche Testebene mit spürbaren Kosten (z. B. überall `@SpringBootTest`).
- *Niedrig:* alles übrige (Benennung, Struktur, kleinere Lücken in Glue-Code).

**Status pro Regel:** ✅ 0 Verstöße · 🟡 1–2 Verstöße, keiner Hoch · 🔴 ≥ 3 Verstöße oder mindestens einer Hoch · – nicht anwendbar.

**Erfüllungsgrad pro Bereich** (Allgemein, Spring Boot, Kotlin, React, TypeScript) = (✅ + 0,5 × 🟡) / Regeln ohne „–“, auf ganze Prozent gerundet.

## 6. Findings formulieren

Jedes Finding enthält:
- Schlüssel `Regel-ID · Pfad · Symbol`, damit es in späteren PRs wiedererkannt wird
- Fundstelle(n) und das konkrete Risiko („Wenn `amount` negativ ist, wird … nicht geprüft“)
- **Einen konkreten Testvorschlag als Code** im Stil und Framework des Projekts (Testname, Arrange-Act-Assert). „Mehr testen“ ohne konkreten Fall ist unzulässig.

Melde nur belegbare Lücken. Sortierung: Schweregrad (Hoch → Niedrig), dann Bereich (Allgemein, Spring Boot, Kotlin, React, TypeScript), dann Regel-ID, dann Pfad. Die ersten 10 Findings ausführlich, weitere als Kurzliste.

## 7. Report

Erstelle den Report exakt nach `assets/report-vorlage.md`. Beantworte darin die Testfragen aus dem Playbook (Abschnitt „Antworten auf die Testfragen“) knapp und mit Codebezug.
