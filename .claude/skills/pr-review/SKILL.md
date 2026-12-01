---
name: pr-review
description: Führt ein Gesamt-Review eines Pull Requests oder Projekts durch, indem es die Fach-Reviews Clean Code, Testabdeckung, Security, Architektur, Performance und Observability passend zur Änderung auswählt, parallel ausführt, ihre Findings dedupliziert und priorisiert und einen gemeinsamen Report mit klarer Merge-Entscheidung (mergebar, mit Auflagen, blockiert) liefert. Verwende diesen Skill immer, wenn ein PR, ein Branch, ein Merge Request oder Änderungen „reviewt“, „geprüft“ oder „vor dem Merge angeschaut“ werden sollen, wenn ein vollständiges oder ganzheitliches Code-Review gewünscht ist, wenn mehrere Prüfsichten gleichzeitig gefragt sind oder /pr-review aufgerufen wird. Für eine einzelne Sicht stattdessen den jeweiligen Fach-Skill verwenden.
---

# PR Review (Orchestrator)

Koordiniere die Fach-Reviews und führe ihre Ergebnisse zu **einem** Report mit **einer** Entscheidung zusammen. Arbeite den Ablauf in `references/playbook.md` ab; die Regeln zum Zusammenführen stehen in `references/zusammenfuehrung.md`.

## Wichtig: Wo dieser Skill läuft

Dieser Skill läuft in der **Hauptsitzung**, nicht als Subagent, weil in Claude Code Subagents keine weiteren Subagents starten können. Die Hauptsitzung startet die Fach-Agents über das Agent-/Task-Werkzeug **parallel** und sammelt ihre Reports ein.

Stehen keine Subagents zur Verfügung (z. B. in claude.ai), wende die Fach-Skills nacheinander selbst an: lies jeweils `SKILL.md` und Playbook des Fach-Skills, erstelle eine verkürzte Fassung seines Reports (Prüfliste und Findings) und führe danach zusammen.

## 1. Fach-Reviews

| Sicht | Agent | Skill | Ausführen |
|---|---|---|---|
| Security | `security-reviewer` | `appsec-review` | immer |
| Testabdeckung | `test-coverage-reviewer` | `test-coverage-review` | immer, wenn Produktivcode geändert ist |
| Clean Code | `clean-code-reviewer` | `clean-code-review` | immer, wenn Produktivcode geändert ist |
| Architektur | `architecture-reviewer` | `architecture-review` | bei Projekt-Reviews oder wenn Auslöser A zutrifft |
| Performance | `performance-reviewer` | `performance-review` | wenn Auslöser P zutrifft |
| Observability | `observability-reviewer` | `observability-review` | wenn Auslöser O zutrifft |

Die Auslöser A, P und O stehen im Playbook (Phase 2). Verlangt die Person ein **vollständiges** Review, laufen alle sechs. Nennt sie bestimmte Sichten, laufen nur diese. Übersprungene Sichten stehen im Report mit Grund.

## 2. Projektkonventionen

Suche nach Merge-Kriterien in `CLAUDE.md`, `REVIEW.md`, `CONTRIBUTING.md` oder `.github/pull_request_template.md` (z. B. „Coverage darf nicht sinken“, „kein Hoch-Finding in Security“). Dort festgelegte Kriterien ersetzen die Standard-Entscheidungsregeln in `references/zusammenfuehrung.md`. Nenne die Quelle im Report-Kopf.

## 3. Ergebnis

Erstelle den Report exakt nach `assets/report-vorlage.md`. Gib die vollständigen Einzelreports nur aus, wenn die Person sie verlangt; biete das am Ende in einem Satz an.

## Grundsätze

- **Nichts ändern.** Alle Fach-Agents arbeiten lesend; der Orchestrator ändert ebenfalls keinen Code. Fixes erscheinen als Vorschläge.
- **Keine neuen Bewertungen erfinden.** Der Orchestrator übernimmt Findings und Schweregrade der Fach-Reviews und ändert sie nur nach den Regeln in `references/zusammenfuehrung.md`.
- **Nachvollziehbar bleiben.** Jedes konsolidierte Finding behält die Schlüssel der Fach-Reviews (`Regel-ID · Pfad · Symbol`).
