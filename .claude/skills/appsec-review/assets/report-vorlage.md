# Security-Review: [Projekt, PR oder Modul]
Geprüft: [Umfang] · Stack: [..] · Datenklassen: [z. B. personenbezogen, Gesundheitsdaten] · Werkzeuge/Konventionen: [Quellen oder „keine gefunden“]

**Gesamtrisiko: [Kritisch / Hoch / Mittel / Niedrig / keine Findings]**

## Sofort handeln
[Nur bei Kritisch-Findings oder Secrets im Repo: je ein Satz mit Verweis auf das Finding. Sonst Abschnitt weglassen.]

## Kurzfazit
[2 bis 3 Sätze: Gesamteindruck, größtes Risiko, größter Hebel]

## Angriffsfläche
| Einstiegspunkt | Methode | Anmeldung | Rolle | Objektprüfung | Bewertung |
|---|---|---|---|---|---|
| [/api/patients/{id}] | GET | ja | ARZT | fehlt | 🔴 F-1 |

## Abhängigkeiten
| Paket | Version | CVE | Schweregrad | Codepfad erreichbar | Fix-Version |
|---|---|---|---|---|---|
[oder „keine bekannten Schwachstellen“ / „nicht geprüft: [Grund]“]

## Übersicht pro Bereich
| Bereich | Erfüllung | ✅ | 🟡 | 🔴 | – | ❔ |
|---|---|---|---|---|---|---|
| Allgemein | xx % | | | | | |
| Gesundheitsdaten | xx % oder „nicht geladen“ | | | | | |
| Spring Boot | xx % oder „nicht geladen“ | | | | | |
| Kotlin | xx % oder „nicht geladen“ | | | | | |
| React | xx % oder „nicht geladen“ | | | | | |
| TypeScript | xx % oder „nicht geladen“ | | | | | |

## Antworten auf die Sicherheitsfragen
- SF-1 Öffentliche Einstiegspunkte: …
- … (SF-1 bis SF-14, SF-15 nur mit Gesundheitsdaten; je 1 bis 2 Sätze mit Codebezug)

## Prüfliste
- S-01 Zugriffskontrolle → 🔴 (F-1)
- S-02 Authentifizierung → ✅
- … (alle Regeln der geladenen Bereiche in ID-Reihenfolge; „–“ und „❔“ mit Kurzbegründung)

## Findings
### F-1 · [Titel] · [Schweregrad] · [Regel-ID] · [OWASP · CWE]
- Schlüssel: [Regel-ID · Pfad · Symbol]
- Fundstelle(n): [Pfad:Zeile, …]
- Problem: [konkret, mit kurzem Codeausschnitt; Secrets maskiert]
- Angriffsszenario: [wer, über welchen Einstiegspunkt, mit welcher Folge]
- Fix:
```[sprache]
[konkreter Fix im Projektstil]
```
- Regressionstest (bei Hoch/Kritisch): [kurzer Testvorschlag]

### Weitere Findings (ab F-11)
- F-11 · [Schlüssel] · [Pfad:Zeile] · [ein Satz]

## Akzeptierte Risiken
- [dokumentierte Ausnahme mit Quelle, oder „keine“]

## Was bereits gut gelöst ist
- [bis zu 4 Punkte, je ein Satz mit Codebezug]

## Maßnahmenplan
**Sofort:** [Kritisch, Secrets rotieren]
**Vor dem nächsten Release:** [Hoch]
**Geplant:** [Mittel]
**Härtung:** [Niedrig/Info, Secret-Scanning und Dependency-Scans in der CI]
