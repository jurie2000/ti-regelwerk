# Observability-Review: [Projekt, PR oder Modul]
Geprüft: [Umfang] · Stack: [..] · Laufzeit: [Docker, Kubernetes, … oder „nicht im Repo“] · Konfiguration/Werkzeuge: [Quellen oder „keine gefunden“]

## Kurzfazit
[2 bis 3 Sätze: Wie gut würde ein Incident bemerkt und aufgeklärt? Größte Lücke, größter Hebel]

## Betriebsbereitschaft
| Bereich | Stand | Bewertung |
|---|---|---|
| Logging (strukturiert, Level, Kontext) | … | ✅ / 🟡 / 🔴 / ❔ |
| Fehler-Sichtbarkeit | … | |
| Metriken | … | |
| Tracing und Korrelation | … | |
| Health / Probes | … | |
| Timeouts und Resilienz | … | |
| Graceful Shutdown | … | |
| Konfiguration (Fail-fast) | … | |
| Frontend-Fehlertracking | … | |

## Abhängigkeiten
| Abhängigkeit | Client | Timeout (Verb./Lesen) | Retry | Circuit Breaker | Fallback |
|---|---|---|---|---|---|
| [Konnektor] | [RestClient] | [– / –] | [nein] | [nein] | [nein] → 🔴 F-1 |

## Incident-Check
| Szenario | Merkt man es? | Findet man es? | Grenzt man es ein? | Bleibt es stabil? |
|---|---|---|---|---|
| [externe API antwortet nicht] | | | | |

## Übersicht pro Bereich
| Bereich | Erfüllung | ✅ | 🟡 | 🔴 | – | ❔ |
|---|---|---|---|---|---|---|
| Allgemein | xx % | | | | | |
| Spring Boot | xx % oder „nicht geladen“ | | | | | |
| Kotlin | xx % oder „nicht geladen“ | | | | | |
| React | xx % oder „nicht geladen“ | | | | | |
| TypeScript | xx % oder „nicht geladen“ | | | | | |

## Antworten auf die Betriebsfragen
- OF-1 Kernprozesse und Abhängigkeiten: …
- … (OF-1 bis OF-12, je 1 bis 2 Sätze mit Codebezug)

## Prüfliste
- OB-01 Strukturiertes Logging → 🟡 (F-3)
- … (alle Regeln der geladenen Bereiche in ID-Reihenfolge; „–“ und „❔“ mit Kurzbegründung)

## Findings
### F-1 · [Titel] · [Schweregrad] · [Regel-ID]
- Schlüssel: [Regel-ID · Pfad · Symbol]
- Fundstelle(n): [Pfad:Zeile, …]
- Incident-Szenario: [was passiert und warum man es nicht merkt oder findet]
- Fix:
```[sprache]
[konkreter Fix bzw. Konfiguration]
```

### Weitere Findings (ab F-11)
- F-11 · [Schlüssel] · [Pfad:Zeile] · [ein Satz]

## Was bereits gut gelöst ist
- [bis zu 4 Punkte, je ein Satz mit Codebezug]

## Maßnahmenplan
**Sofort:** [unsichtbare Fehler, fehlende Timeouts]
**Als Nächstes:** [Kontext, Metriken, Korrelation]
**Ausbauen:** [Tracing, Dashboards und Alarme als Code, Runbooks]
