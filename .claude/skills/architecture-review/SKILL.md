---
name: architecture-review
description: Prüft Projekte und Pull Requests auf Architekturverstöße und liefert priorisierte Findings mit Zielstruktur, konkretem Umbauschritt und Architekturtest. Bewertet Abhängigkeitsrichtung, Zyklen zwischen Modulen und Paketen, Schichtverletzungen, fachliche Schnitte, Modulgrenzen, Datenhoheit, Anti-Corruption-Layer und Ports/Adapter und wendet zusätzliche Regeln für Spring Boot, Kotlin, React und TypeScript an. Verwende diesen Skill immer, wenn Struktur, Module, Pakete, Schichten, Abhängigkeiten zwischen Komponenten, Kopplung, Modularisierung oder die Einhaltung einer Zielarchitektur geprüft werden sollen, auch wenn nicht ausdrücklich „Architektur“ gesagt wird, und wenn Begriffe wie hexagonale Architektur, Clean Architecture, Onion, Ports and Adapters, Modulith, Microservices, Bounded Context, DDD, ADR, ArchUnit, Konsist, dependency-cruiser, madge oder zyklische Abhängigkeit fallen. Nicht für Methoden- und Klassenebene (dafür clean-code-review).
---

# Architecture Review

Bewerte, ob die Struktur des Codes eine wartbare, entkoppelte Architektur ergibt und ob sie der beabsichtigten Zielarchitektur entspricht. Arbeite den Ablauf in `references/playbook.md` Schritt für Schritt ab; dieses Dokument legt Umfang, Regeln, Bewertung und Report fest.

## Grundsätze

- **Aus dem Code ableiten.** Architektur wird an Build-Modulen, Paketen, Importen und Konfiguration festgemacht, nicht an Vermutungen über Absichten.
- **Soll vor Ist.** Gibt es eine dokumentierte Zielarchitektur (ADRs, `docs/architecture`, arc42, ArchUnit-/Konsist-Tests, dependency-cruiser-Regeln), wird gegen sie geprüft. Ohne Soll wird das Ist beschrieben und gegen die allgemeinen Regeln geprüft; Verstöße gegen ein nicht dokumentiertes Muster höchstens als Mittel melden.
- **Pragmatisch bleiben.** Nicht jedes Projekt braucht hexagonale Architektur. Bewertet wird, ob die Struktur zum Umfang passt und konsequent ist.
- **Abgrenzung:** Klassen- und Methodenebene (SRP einer Klasse, Benennung, Law of Demeter) gehört zu `clean-code-review`.

## 1. Prüfumfang festlegen

- **Pull Request:** neue oder geänderte Imports, Build-Abhängigkeiten (`build.gradle(.kts)`, `package.json`), neue Module, Pakete oder Ordner sowie Klassen, die Modul- oder Schichtgrenzen überschreiten.
- **Projekt:** Gesamtstruktur aller Module und Pakete.
- **Fundstellen** als `Pfad:Zeile` (Import- oder Abhängigkeitszeile); Zyklen als Pfad `A → B → C → A`.

## 2. Stack erkennen und Regeln laden

| Datei | Regeln | Laden wenn |
|---|---|---|
| `references/playbook.md` | Ablauf und Architekturfragen | immer |
| `references/allgemein.md` | AR-01 bis AR-12 | immer |
| `references/spring-boot.md` | ASB-01 bis ASB-08 | `spring-boot` im Build |
| `references/kotlin.md` | AKT-01 bis AKT-05 | `.kt`-Dateien oder Kotlin-Plugin |
| `references/react.md` | ARE-01 bis ARE-07 | `react` in `package.json` |
| `references/typescript.md` | ATS-01 bis ATS-05 | `tsconfig.json` |
| `assets/report-vorlage.md` | Report | immer |

## 3. Soll-Architektur ermitteln

Suche nach `docs/adr/`, `doc/architecture/`, `ARCHITECTURE.md`, arc42-Dokumenten, ArchUnit- oder Konsist-Tests, Spring-Modulith-Tests (`ApplicationModules.of(...).verify()`), `.dependency-cruiser.*`, ESLint-Regeln wie `import/no-restricted-paths` oder `eslint-plugin-boundaries`. Fasse das Soll im Report-Kopf in einem Satz zusammen, sonst „kein Soll dokumentiert“.

## 4. Abhängigkeitsgraph erstellen

1. Build-Module und ihre Abhängigkeiten aus den Build-Dateien lesen.
2. Paket- bzw. Ordnerabhängigkeiten über Importe ermitteln (`grep` auf `import`).
3. Vorhandene Werkzeuge nutzen, wenn konfiguriert. Werkzeuge, die Installation oder Netzwerk brauchen (`npx madge --circular`, `npx depcruise`), nur nach Rückfrage.
4. Graph als Mermaid-Diagramm für den Report skizzieren (nur Module bzw. Top-Level-Pakete, Verstöße rot markiert).

## 5. Bewerten

Gleiche Regel + gleiche Ursache an mehreren Stellen = **ein Finding**. Ein Vorkommen ist kein Verstoß, wenn eine Ausnahme der Regel oder eine dokumentierte Entscheidung (ADR) greift.

**Schweregrad pro Finding:**
- *Hoch:* Zyklus zwischen Build-Modulen oder Schichten; Fachkern hängt direkt an Infrastruktur oder Framework, obwohl das Soll es verbietet; Verstoß gegen eine dokumentierte Architekturregel; Zugriff auf Daten eines anderen Moduls an dessen API vorbei.
- *Mittel:* Schichtüberspringen; Zyklen zwischen Paketen innerhalb eines Moduls; Sammelmodule (`common`, `shared`, `util`) mit Fachlogik; externe Modelle im Fachkern ohne Übersetzung.
- *Niedrig:* uneinheitliche Struktur, fehlende Architekturtests, kleinere Zuordnungsfehler.

**Status pro Regel:** ✅ 0 Verstöße · 🟡 1–2 Verstöße, keiner Hoch · 🔴 ≥ 3 Verstöße oder mindestens einer Hoch · – nicht anwendbar · ❔ nicht prüfbar.

**Erfüllungsgrad pro Bereich** = (✅ + 0,5 × 🟡) / Regeln ohne „–“ und „❔“, auf ganze Prozent gerundet.

## 6. Findings formulieren

Jedes Finding enthält:
- Schlüssel `Regel-ID · Pfad · Symbol` (Symbol = Modul, Paket oder Klasse)
- Fundstelle(n) und den Abhängigkeitspfad
- warum es schadet (welche Änderung dadurch teurer oder riskanter wird)
- **Zielstruktur und konkreten Umbauschritt** (z. B. „Interface `PatientRepository` nach `domain` verschieben, JPA-Implementierung in `adapter.persistence`“)
- **Architekturtest**, der die Regel künftig absichert (ArchUnit, Konsist, Spring Modulith, dependency-cruiser), als Code

Sortierung: Schweregrad, dann Bereich (Allgemein, Spring Boot, Kotlin, React, TypeScript), dann Regel-ID, dann Pfad. Die ersten 10 Findings ausführlich, weitere als Kurzliste.

## 7. Report

Erstelle den Report exakt nach `assets/report-vorlage.md` und beantworte die Architekturfragen aus dem Playbook knapp und mit Codebezug.
