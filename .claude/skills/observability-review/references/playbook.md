# Playbook: Ablauf eines Observability-Reviews

Arbeite die Phasen in dieser Reihenfolge ab. Jede Phase beantwortet feste **Betriebsfragen (OF)**; die Antworten landen im Report-Abschnitt „Antworten auf die Betriebsfragen“.

## Phase 1 – Laufzeit und Kernprozesse

1. Laufzeitumgebung erfassen (SKILL.md, Abschnitt 3): Container, Orchestrierung, Anzahl Instanzen.
2. Kernprozesse und externe Abhängigkeiten auflisten (Datenbank, Message-Broker, Konnektor/TI-Dienste, Drittanbieter-APIs, Identity Provider).
3. Die drei wichtigsten Fehlerszenarien festlegen (z. B. „externe API antwortet nicht“, „Nachricht kann nicht verarbeitet werden“, „Datenbank langsam“).

- **OF-1** Welche Kernprozesse und Abhängigkeiten gibt es, und welche Ausfälle sind am wahrscheinlichsten bzw. teuersten?

## Phase 2 – Logging

- **OF-2** Sind Logs strukturiert, einheitlich und mit passendem Level geschrieben?
- **OF-3** Enthalten Logs genug Kontext (fachliche IDs, Korrelations- bzw. Trace-ID), um einen einzelnen Vorgang nachzuverfolgen?

## Phase 3 – Fehlerbehandlung und Sichtbarkeit

Suche nach leeren `catch`-Blöcken, `catch` mit `return null`/Default ohne Log, `runCatching` ohne Auswertung, Promise-Ketten ohne Fehlerbehandlung, doppeltem Log-and-throw.

- **OF-4** Wird jeder unerwartete Fehler genau einmal mit Kontext sichtbar, und gehen Ursachen (`cause`) nicht verloren?

## Phase 4 – Metriken

- **OF-5** Gibt es Metriken für Durchsatz, Fehlerrate und Dauer der Kernprozesse sowie für fachliche Ereignisse, ohne Labels mit hoher Kardinalität?

## Phase 5 – Tracing und Korrelation

- **OF-6** Lässt sich ein Vorgang über Servicegrenzen (HTTP, Messaging) und vom Frontend bis ins Backend verfolgen?

## Phase 6 – Health und Lebenszyklus

- **OF-7** Gibt es getrennte Liveness- und Readiness-Checks, und sind sie in den Deployment-Manifesten verdrahtet?
- **OF-8** Fährt der Service kontrolliert herunter, ohne laufende Requests oder Nachrichten zu verlieren?

## Phase 7 – Resilienz externer Aufrufe

Erstelle eine **Abhängigkeitstabelle**: Abhängigkeit · Client · Verbindungs-Timeout · Lese-Timeout · Retry (Anzahl, Backoff, nur idempotent?) · Circuit Breaker · Fallback.

- **OF-9** Hat jeder externe Aufruf Timeouts, und sind Retries begrenzt, mit Backoff und nur für idempotente Operationen?
- **OF-10** Bleibt das System bei Ausfall einer Abhängigkeit kontrolliert (Circuit Breaker, Fallback, verständliche Fehlermeldung)?

## Phase 8 – Konfiguration

- **OF-11** Wird Konfiguration beim Start validiert, sodass Fehler sofort und nicht erst im Betrieb auffallen?

## Phase 9 – Frontend

- **OF-12** Werden Fehler im Browser (Render-Fehler, unbehandelte Promises, fehlgeschlagene Requests) erfasst und gemeldet?

## Phase 10 – Stack-spezifische Regeln

Prüfe die geladenen Stack-Regeln (OSB, OKT, ORE, OTS). Melde ein Problem nur einmal, unter der spezifischsten Regel.

## Phase 11 – Incident-Check und Report

1. Für die drei Fehlerszenarien aus Phase 1 prüfen: **Merkt man es? Findet man es? Grenzt man es ein? Bleibt das System stabil?**
2. Findings bilden, bewerten, sortieren (SKILL.md, Abschnitte 4 und 5).
3. Maßnahmenplan: **Sofort** (unsichtbare Fehler, fehlende Timeouts), **Als Nächstes** (Kontext, Metriken, Korrelation), **Ausbauen** (Tracing, Dashboards und Alarme als Code, Runbooks).
