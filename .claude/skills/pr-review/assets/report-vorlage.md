# PR-Review: [Titel oder Branch]
Basis: [basis] · Umfang: [n Dateien, +x / −y Zeilen] · Merge-Kriterien: [Projektquelle oder „Standard“]

## Entscheidung: [🔴 Blockiert / 🟡 Mergebar mit Auflagen / 🟢 Mergebar]
[1 bis 2 Sätze Begründung]

## Was der PR ändert
[RF-1: 2 bis 3 Sätze]

## Übersicht der Sichten
| Sicht | Geprüft | Erfüllung | Höchster Schweregrad | Findings |
|---|---|---|---|---|
| Security | ja | xx % | [..] | n |
| Testabdeckung | ja | xx % · Diff-Coverage xx % | [..] | n |
| Clean Code | ja | Rot xx % · Orange xx % · Sprache xx % | [..] | n |
| Architektur | ja / nein: [Grund] | | | |
| Performance | ja / nein: [Grund] | | | |
| Observability | ja / nein: [Grund] | | | |

## Auflagen vor dem Merge
1. [K-1 · Titel · Schweregrad · Sicht] – [ein Satz, was zu tun ist]
2. …
[oder „keine“]

## Konsolidierte Findings
### K-1 · [Titel] · [Schweregrad] · [federführende Sicht]
- Schlüssel: [Regel-ID · Pfad · Symbol]
- Auch gemeldet von: [Sicht: Schlüssel, … oder „–“]
- Fundstelle(n): [Pfad:Zeile, …]
- Problem: [konkret]
- Fix:
```[sprache]
[Fix aus dem federführenden Review, ggf. ergänzt]
```
- Regressionstest: [falls vorhanden]

### Weitere Findings (ab K-16)
- K-16 · [Schweregrad] · [Sicht] · [Schlüssel] · [ein Satz]

## Konflikte zwischen Sichten
- [Sicht A empfiehlt …, Sicht B empfiehlt … → Empfehlung: … weil …]
[oder „keine“]

## Nicht geprüft
- [Sicht oder Regel – Grund]

## Wiederkehrende Muster
[RF-5: bis zu 3 Punkte, die in mehreren Sichten auftauchen und unabhängig vom PR angegangen werden sollten]

## Was bereits gut gelöst ist
- [bis zu 4 Punkte aus den Fach-Reviews]

*Die vollständigen Einzelreports kann ich auf Wunsch ausgeben.*
