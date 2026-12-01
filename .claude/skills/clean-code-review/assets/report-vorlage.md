# CCD-Review: [Projekt, PR oder Datei]
Geprüft: [Dateien bzw. PR-Diff, Umfang] · Sprache: [..] · Sprachdateien: [kotlin.md, typescript.md oder „keine“] · Konventionen: [Quellen oder „keine gefunden“]

## Kurzfazit
[2 bis 3 Sätze: Gesamteindruck, größter Hebel]

## Übersicht pro Grad
| Grad   | Erfüllung | ✅ | 🟡 | 🔴 | – |
|--------|-----------|----|----|----|---|
| Rot    | xx %      |    |    |    |   |
| Orange | xx %      |    |    |    |   |
| Gelb   | xx % oder „nicht geprüft“ | | | | |
| Grün   | xx % oder „nicht geprüft“ | | | | |
| Blau (B-01) | ✅ / 🟡 / 🔴 | | | | |
| Sprache ([Kotlin/TypeScript]) | xx % oder „nicht geladen“ | | | | |

## Prüfliste
Roter Grad
- R-01 DRY → 🟡 (F-1)
- R-02 KISS → ✅
- … (alle Regeln der geprüften Grade in ID-Reihenfolge, „–“ mit Kurzbegründung)

Sprache
- K-01 Null-Safety → ✅
- T-01 Typsicherheit → 🔴 (F-2)
- … (alle geladenen K- und T-Regeln in ID-Reihenfolge; Verweise aus CCD-Regeln als „→ siehe K-03“)

## Findings
### F-1 · [Titel] · [Schweregrad] · [Regel-ID]
- Schlüssel: [Regel-ID · Pfad · Symbol]
- Fundstelle(n): [Pfad:Zeile, …]
- Problem: [konkret, mit kurzem Codeausschnitt]
- Verbesserung: [Refactoring-Name oder Beispielcode]

### Weitere Findings (ab F-11)
- F-11 · [Schlüssel] · [Pfad:Zeile] · [ein Satz]

## Unnötige Kommentare (O-05)
- [Pfad:Zeile] „[Kommentar gekürzt]“ → entfernen / ersetzen durch `[Name oder Methode]`

## Was bereits gut gelöst ist
- [bis zu 4 Regeln mit ✅, je ein Satz mit Codebezug]

## Empfohlene Reihenfolge
1. [Findings in Sortierreihenfolge zusammengefasst]
2. …
