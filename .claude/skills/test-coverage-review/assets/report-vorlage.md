# Test-Review: [Projekt, PR oder Modul]
Geprüft: [Umfang] · Stack: [z. B. Kotlin, Spring Boot 3.x, React 18, TypeScript] · Testwerkzeuge: [..] · Konventionen: [Quellen oder „keine gefunden“]

## Kurzfazit
[2 bis 3 Sätze: Gesamteindruck, größtes Risiko, größter Hebel]

## Abdeckung
| Bereich/Modul | Line | Branch | Schwelle | Quelle |
|---|---|---|---|---|
| gesamt | xx % | xx % | 80 / 70 % | [Report-Pfad oder „Schätzung“] |
| [Modul] | | | | |

Kritische Bereiche mit niedrigster Abdeckung:
1. [Pfad] – [Line/Branch] – [warum kritisch]

## Testpyramide
Unit: [Anzahl] · Integration: [Anzahl] · Contract: [Anzahl] · E2E: [Anzahl] → [Pyramide / Eiswaffel / Sanduhr, ein Satz]

## Übersicht pro Bereich
| Bereich | Erfüllung | ✅ | 🟡 | 🔴 | – |
|---|---|---|---|---|---|
| Allgemein | xx % | | | | |
| Spring Boot | xx % oder „nicht geladen“ | | | | |
| Kotlin | xx % oder „nicht geladen“ | | | | |
| React | xx % oder „nicht geladen“ | | | | |
| TypeScript | xx % oder „nicht geladen“ | | | | |

## Antworten auf die Testfragen
- TF-1 Testarten: …
- TF-2 Verhältnis: …
- … (TF-1 bis TF-14, je 1 bis 2 Sätze mit Codebezug)

## Prüfliste
- A-01 Abdeckungsschwellen → 🟡 (F-2)
- A-02 Testpyramide → ✅
- … (alle Regeln der geladenen Bereiche in ID-Reihenfolge, „–“ mit Kurzbegründung)

## Findings
### F-1 · [Titel] · [Schweregrad] · [Regel-ID]
- Schlüssel: [Regel-ID · Pfad · Symbol]
- Fundstelle(n): [Pfad:Zeile, …]
- Risiko: [welcher Fehler unentdeckt bliebe]
- Testvorschlag:
```[sprache]
[konkreter Test im Projektstil]
```

### Weitere Findings (ab F-11)
- F-11 · [Schlüssel] · [Pfad:Zeile] · [ein Satz]

## Was bereits gut gelöst ist
- [bis zu 4 Punkte, je ein Satz mit Codebezug]

## Maßnahmenplan
**Sofort:** [Hoch-Findings]
**Als Nächstes:** [Mittel-Findings]
**Später:** [Niedrig, Infrastruktur wie Coverage-Gates oder Mutation-Testing]
