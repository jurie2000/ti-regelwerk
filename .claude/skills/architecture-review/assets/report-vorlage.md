# Architektur-Review: [Projekt, PR oder Modul]
Geprüft: [Umfang] · Stack: [..] · Soll: [ein Satz oder „kein Soll dokumentiert“] · Werkzeuge: [ArchUnit, Konsist, Modulith, depcruise … oder „keine“]

## Kurzfazit
[2 bis 3 Sätze: erkennbares Muster, größtes strukturelles Risiko, größter Hebel]

## Struktur und Abhängigkeiten
```mermaid
graph LR
  web --> application --> domain
  adapter --> domain
  %% Verstöße als gestrichelte Kante mit Finding-Nummer
```
Zyklen: [A → B → A (F-1) oder „keine gefunden“]

## Übersicht pro Bereich
| Bereich | Erfüllung | ✅ | 🟡 | 🔴 | – | ❔ |
|---|---|---|---|---|---|---|
| Allgemein | xx % | | | | | |
| Spring Boot | xx % oder „nicht geladen“ | | | | | |
| Kotlin | xx % oder „nicht geladen“ | | | | | |
| React | xx % oder „nicht geladen“ | | | | | |
| TypeScript | xx % oder „nicht geladen“ | | | | | |

## Antworten auf die Architekturfragen
- AF-1 Muster: …
- … (AF-1 bis AF-12, je 1 bis 2 Sätze mit Codebezug)

## Prüfliste
- AR-01 Abhängigkeitsrichtung → 🔴 (F-1)
- … (alle Regeln der geladenen Bereiche in ID-Reihenfolge; „–“ und „❔“ mit Kurzbegründung)

## Findings
### F-1 · [Titel] · [Schweregrad] · [Regel-ID]
- Schlüssel: [Regel-ID · Pfad · Symbol]
- Fundstelle(n): [Pfad:Zeile, Abhängigkeitspfad]
- Warum es schadet: [welche Änderung teurer oder riskanter wird]
- Zielstruktur und Umbauschritt: [konkret]
- Architekturtest:
```[sprache]
[ArchUnit-, Konsist-, Modulith- oder depcruise-Regel]
```

### Weitere Findings (ab F-11)
- F-11 · [Schlüssel] · [Pfad:Zeile] · [ein Satz]

## Was bereits gut gelöst ist
- [bis zu 4 Punkte, je ein Satz mit Codebezug]

## Maßnahmenplan
**Zuerst:** [Zyklen, Kernabhängigkeiten]
**Dann:** [Grenzen schärfen]
**Absichern:** [Architekturtests in der CI]
