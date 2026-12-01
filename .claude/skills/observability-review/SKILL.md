---
name: observability-review
description: Prüft Code, Pull Requests und ganze Projekte auf Betriebsreife und Observability und liefert priorisierte Findings mit Fix als Code. Bewertet strukturiertes Logging, Log-Level, verschluckte Fehler, Kontext und Korrelations-IDs, Metriken, verteiltes Tracing, Health-, Liveness- und Readiness-Checks, Timeouts, Retries und Circuit Breaker, Graceful Shutdown, Konfiguration und Fehlertracking im Frontend und wendet zusätzliche Regeln für Spring Boot, Kotlin, React und TypeScript an. Verwende diesen Skill immer, wenn geprüft werden soll, ob ein System in Produktion überwachbar und robust ist, auch wenn nicht ausdrücklich „Observability“ gesagt wird, und wenn Begriffe wie Logging, MDC, Trace-ID, OpenTelemetry, Micrometer, Prometheus, Actuator, Health Check, Kubernetes-Probes, Timeout, Retry, Resilience4j, Circuit Breaker, Graceful Shutdown, Sentry, Error Boundary oder Incident fallen. Nicht für Datenschutz in Logs (dafür appsec-review) und nicht für Performance (dafür performance-review).
---

# Observability Review

Bewerte, ob das System in Produktion **auffällt, wenn etwas schiefgeht**, ob sich die Ursache **finden und eingrenzen** lässt und ob es mit **ausfallenden Abhängigkeiten** kontrolliert umgeht. Arbeite den Ablauf in `references/playbook.md` Schritt für Schritt ab; dieses Dokument legt Umfang, Regeln, Bewertung und Report fest.

## Grundsätze

- **Vom Incident her denken.** Für jedes wichtige Fehlerszenario gilt die Frage: Merkt man es (Metrik, Alarm), findet man es (Log mit Kontext), grenzt man es ein (Trace, Korrelations-ID)?
- **Code und Repo-Konfiguration.** Geprüft wird, was im Repository liegt: Code, Anwendungskonfiguration, Dockerfiles, Kubernetes-/Helm-Manifeste, Compose-Dateien. Was nur in der Plattform konfiguriert ist (Alarme, Dashboards außerhalb des Repos), wird als ❔ markiert statt geraten.
- **Abgrenzung:** Ob sensible Daten in Logs landen, prüft `appsec-review` (S-07, GD-02); hier geht es darum, ob genug und das Richtige geloggt wird. Laufzeitverhalten unter Last prüft `performance-review`.

## 1. Prüfumfang festlegen

- **Pull Request:** neue oder geänderte externe Aufrufe, Fehlerbehandlung, Logging, Listener und Jobs, Konfiguration, Deployment-Dateien, neue Endpunkte und Services.
- **Projekt:** alle Services und das Frontend, beginnend mit den Kernprozessen.
- **Fundstellen** als `Pfad:Zeile`.

## 2. Stack erkennen und Regeln laden

| Datei | Regeln | Laden wenn |
|---|---|---|
| `references/playbook.md` | Ablauf und Betriebsfragen | immer |
| `references/allgemein.md` | OB-01 bis OB-12 | immer |
| `references/spring-boot.md` | OSB-01 bis OSB-08 | `spring-boot` im Build |
| `references/kotlin.md` | OKT-01 bis OKT-05 | `.kt`-Dateien oder Kotlin-Plugin |
| `references/react.md` | ORE-01 bis ORE-06 | `react` in `package.json` |
| `references/typescript.md` | OTS-01 bis OTS-05 | `tsconfig.json` |
| `assets/report-vorlage.md` | Report | immer |

## 3. Laufzeitumgebung und Konventionen ermitteln

Suche nach `Dockerfile`, `docker-compose*.yml`, `k8s/`, `helm/`, `charts/`, `*.tf`, Logging-Konfiguration (`logback-spring.xml`, `log4j2*.xml`, `logging.*` in `application*.yml`, `pino`-Konfiguration), Observability-Konfiguration (`management.*`, OpenTelemetry-Agent, Sentry-Init), Runbooks und Dashboards als Code. Nenne die Quellen im Report-Kopf, sonst „keine gefunden“.

## 4. Bewerten

Gleiche Regel + gleiche Ursache an mehreren Stellen = **ein Finding**.

**Schweregrad pro Finding:**
- *Hoch:* Fehler in Kernprozessen bleiben unsichtbar (verschluckte Exceptions, Fehler nur als `null` ohne Log); externe Aufrufe ohne Timeout; deployter Service ohne Health-Check bzw. Readiness; Retries ohne Begrenzung oder auf nicht idempotente Operationen; Hintergrundjobs, deren Scheitern niemand bemerkt.
- *Mittel:* unstrukturierte oder kontextlose Logs in Kernprozessen; fehlende Korrelation über Servicegrenzen; fehlende Metriken für Kernprozesse; falsche Log-Level in großem Umfang; Liveness-Check prüft externe Abhängigkeiten; kein Graceful Shutdown bei Nachrichtenverarbeitung.
- *Niedrig:* kleinere Lücken, uneinheitliche Felder, fehlende Betriebsdokumentation.

**Status pro Regel:** ✅ 0 Verstöße · 🟡 1–2 Verstöße, keiner Hoch · 🔴 ≥ 3 Verstöße oder mindestens einer Hoch · – nicht anwendbar · ❔ nicht prüfbar.

**Erfüllungsgrad pro Bereich** = (✅ + 0,5 × 🟡) / Regeln ohne „–“ und „❔“, auf ganze Prozent gerundet.

## 5. Findings formulieren

Jedes Finding enthält:
- Schlüssel `Regel-ID · Pfad · Symbol`
- Fundstelle(n) und kurzen Codeausschnitt
- **Incident-Szenario** in einem Satz: was in Produktion passiert und warum man es nicht merkt oder nicht findet
- **Fix als Code** bzw. Konfiguration im Stil des Projekts

Sortierung: Schweregrad, dann Bereich (Allgemein, Spring Boot, Kotlin, React, TypeScript), dann Regel-ID, dann Pfad. Die ersten 10 Findings ausführlich, weitere als Kurzliste.

## 6. Report

Erstelle den Report exakt nach `assets/report-vorlage.md`. Fülle die Tabelle „Betriebsbereitschaft“ und den „Incident-Check“ für die drei wichtigsten Fehlerszenarien aus und beantworte die Betriebsfragen aus dem Playbook knapp und mit Codebezug.
