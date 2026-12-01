# Performance-Review: [Projekt, PR oder Modul]
Geprüft: [Umfang] · Stack: [..] · Mengengerüst: [Angaben oder „Annahme: …“] · Messdaten/Budgets: [Quellen oder „keine gefunden“]

## Kurzfazit
[2 bis 3 Sätze: größtes Skalierungsrisiko, größter Hebel]

## Hot Paths
| Pfad | Art | Abfragen/Requests pro Aufruf | Begrenzung | Bewertung |
|---|---|---|---|---|
| [GET /api/rezepte] | Liste | [1 + n] | [keine] | 🔴 F-1 |

## Übersicht pro Bereich
| Bereich | Erfüllung | ✅ | 🟡 | 🔴 | – | ❔ |
|---|---|---|---|---|---|---|
| Allgemein | xx % | | | | | |
| Spring Boot | xx % oder „nicht geladen“ | | | | | |
| Kotlin | xx % oder „nicht geladen“ | | | | | |
| React | xx % oder „nicht geladen“ | | | | | |
| TypeScript | xx % oder „nicht geladen“ | | | | | |

## Antworten auf die Performance-Fragen
- PF-1 Hot Paths und Mengen: …
- … (PF-1 bis PF-12, je 1 bis 2 Sätze mit Codebezug)

## Prüfliste
- P-01 N+1 → 🔴 (F-1)
- … (alle Regeln der geladenen Bereiche in ID-Reihenfolge; „–“ und „❔“ mit Kurzbegründung)

## Findings
### F-1 · [Titel] · [Schweregrad] · [Regel-ID] · [Hot Path ja/nein]
- Schlüssel: [Regel-ID · Pfad · Symbol]
- Fundstelle(n): [Pfad:Zeile, …]
- Wachstumsverhalten: [z. B. 1 + n Abfragen pro Seite; Annahme zur Menge]
- Fix:
```[sprache]
[konkreter Fix im Projektstil]
```
- Messvorschlag: [Werkzeug und Kennzahl für Vorher/Nachher]

### Weitere Findings (ab F-11)
- F-11 · [Schlüssel] · [Pfad:Zeile] · [ein Satz]

## Was bereits gut gelöst ist
- [bis zu 4 Punkte, je ein Satz mit Codebezug]

## Maßnahmenplan
**Sofort:** [Hoch auf Hot Paths]
**Als Nächstes:** [Mittel]
**Absichern:** [Query-Zähler in Tests, Budgets, Lighthouse-CI, Metriken]
