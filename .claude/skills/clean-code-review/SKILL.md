---
name: clean-code-review
description: Prüft Quellcode und Pull Requests auf Clean-Code-Verstöße nach dem Clean Code Developer (CCD) Wertesystem und liefert konkrete Verbesserungsvorschläge. Verwende diesen Skill immer, wenn Code oder ein PR bewertet, geprüft, gereviewt oder verbessert werden soll, wenn Code zu kompliziert, unsauber oder schwer lesbar wirkt, wenn nach unnötigen Kommentaren, Duplikation, schlechter Benennung, zu langen Methoden oder zu großen Klassen gefragt wird wenn idiomatisches Kotlin oder TypeScript gefragt ist (z. B. `!!`, Scope-Funktionen, `any`, Casts, Enums) oder wenn Begriffe wie Clean Code, CCD, KISS, DRY, SOLID, YAGNI, Code Smell oder Refactoring fallen, auch wenn nicht ausdrücklich "Review" gesagt wird. Nicht für das Schreiben neuer Features, Linter-Konfiguration oder die Prüfung von CI, Tests und Entwicklungsprozessen.
---

# Clean Code Review

Bewerte Quellcode nach den Regeln in `references/`. Für Kotlin und TypeScript gelten zusätzlich die Sprachdateien (Abschnitt 3a). Bewerte nur, was im Code sichtbar ist; Prozesse, CI, Tests, Coverage und Repo-Artefakte nicht.

## 1. Prüfumfang festlegen

- **Pull Request:** Geprüft werden alle im Diff hinzugefügten oder geänderten Zeilen. Die umschließende Methode und Klasse dienen als Kontext. Ein Vorkommen zählt nur, wenn mindestens eine seiner Zeilen im Diff liegt.
- **Dateien ohne Diff:** Geprüft wird der vollständige Inhalt.
- **Fundstellen** immer als `Pfad:Zeile` (bei PRs: Zeilennummer der neuen Fassung).

## 2. Projektkonventionen ermitteln

Suche im zugänglichen Repo nach Linter-/Formatter-Konfiguration (z. B. `.editorconfig`, `.eslintrc*`, `pyproject.toml`, `.pylintrc`, `ruff.toml`, `checkstyle.xml`, `.rubocop.yml`, `detekt.yml`, `tsconfig.json`, `eslint.config.*`, `biome.json`, `.prettierrc`). Dort festgelegte Werte ersetzen die Schwellenwerte in `references/`. Nenne die gefundenen Quellen im Report-Kopf, sonst „keine gefunden“.

## 3. Regeln laden

| Datei | Regeln | Laden |
|---|---|---|
| `references/rot.md` | R-01 bis R-05 | immer |
| `references/orange.md` | O-01 bis O-04 | immer |
| `references/kommentare.md` | O-05 | immer |
| `references/blau.md` | B-01 | immer |
| `references/gelb.md` | Y-01 bis Y-05 | nur wenn Bedingung G erfüllt |
| `references/gruen.md` | G-01 bis G-03 | nur wenn Bedingung G erfüllt |
| `references/kotlin.md` | Kotlin-Anpassungen der CCD-Regeln, K-01 bis K-09 | wenn `.kt`/`.kts` im Prüfumfang |
| `references/typescript.md` | TypeScript-Anpassungen der CCD-Regeln, T-01 bis T-09 | wenn `.ts`/`.tsx` im Prüfumfang |
| `assets/report-vorlage.md` | Report | immer |

**Bedingung G:** Erfüllungsgrad Rot ≥ 80 % **und** Orange ≥ 80 % (ungerundet), **oder** die Person verlangt ausdrücklich ein vollständiges Review. Sonst stehen Gelb und Grün im Report als „nicht geprüft“.

## 3a. Sprachdateien (Kotlin, TypeScript)

- **Teil A** jeder Sprachdatei passt Signale, Ausnahmen und Fix-Idiome der CCD-Regeln an die Sprache an. Er gilt, sobald die jeweilige CCD-Regel geprüft wird, und erzeugt keine eigenen Regeln.
- **Teil B** enthält eigene **Sprachregeln** (K-…, T-…). Sie werden immer geprüft, unabhängig von Bedingung G, und bilden in der Übersicht den eigenen Bereich **Sprache**. Sie gehen nicht in die Erfüllungsgrade Rot und Orange ein und verändern Bedingung G nicht.
- **Kein Doppelzählen:** Benennt eine Sprachregel ein Problem genauer als eine CCD-Regel, wird es nur unter der Sprachregel gemeldet; die CCD-Regel verweist in der Prüfliste darauf („→ siehe K-03“).
- Liegen beide Sprachen im Prüfumfang, werden beide Dateien geladen; der Bereich Sprache fasst K- und T-Regeln zusammen.

## 4. Vorkommen zählen

- Ein **Vorkommen** ist eine Stelle (Methode, Klasse, Kommentar), die eine Regel verletzt. Bei R-01 ist ein Vorkommen eine Gruppe zusammengehöriger Duplikate.
- Ein Vorkommen ist nur dann ein Verstoß, wenn keine **Ausnahme** der Regel und keine Projektkonvention greift. Greift eine Ausnahme bei einem Grenzfall, nenne sie in einem Halbsatz in der Prüfliste.
- Schwellenwerte in `references/` sind feste Grenzen. Abweichung nur über eine dort genannte Ausnahme.

## 5. Schweregrad und Status

**Schweregrad pro Finding:**
- *Hoch:* ≥ 3 Vorkommen derselben Regel mit derselben Ursache, oder ein Schwellenwert um ≥ 100 % überschritten.
- *Mittel:* 2 Vorkommen, oder ein Schwellenwert um 50 bis 99 % überschritten.
- *Niedrig:* alle übrigen.

**Status pro Regel:**

| Status | Bedingung |
|---|---|
| ✅ | 0 Verstöße |
| 🟡 | 1 bis 2 Verstöße, keiner mit Schweregrad Hoch |
| 🔴 | ≥ 3 Verstöße oder mindestens ein Finding mit Schweregrad Hoch |
| – | Das geprüfte Konstrukt fehlt im Prüfumfang (siehe „Nicht anwendbar“ in der jeweiligen Regel) |

**Erfüllungsgrad pro Grad** = (Anzahl ✅ + 0,5 × Anzahl 🟡) / Anzahl Regeln ohne „–“. Im Report auf ganze Prozent runden; Vergleiche mit 80 % ungerundet. Gibt es keine anwendbare Regel, steht „–“. Blau (nur B-01) erhält keinen Prozentwert, nur den Status. Der Bereich Sprache erhält einen Erfüllungsgrad nach derselben Formel über alle geladenen K- und T-Regeln.

## 6. Findings bilden und sortieren

- Gleiche Regel + gleiche Ursache an mehreren Stellen = **ein** Finding mit allen Fundstellen.
- Jedes Finding: Fundstelle(n), konkretes Problem mit kurzem Codeausschnitt, konkreter Fix (Refactoring-Name oder Codebeispiel). Ein Fix ohne Ziel („besser benennen“) ist unzulässig; nenne den neuen Namen.
- Jedes Finding hat einen **Schlüssel** `Regel-ID · Pfad · Symbol` (Symbol = Methode oder Klasse), damit es in späteren PRs wiedererkannt wird.
- Melde nur belegbare Verstöße. Wenn keine Regel verletzt ist, lautet das Ergebnis „keine relevanten Findings“.
- Kommentare (O-05) erscheinen nur im Abschnitt „Unnötige Kommentare“, nicht unter den Findings.

**Sortierung** (jeweils nächstes Kriterium bei Gleichstand):
1. Grad: Rot, Orange, Sprache, Gelb, Grün, Blau
2. Fokusregeln vor übrigen Regeln. Fokusregeln: R-02, R-05, B-01, K-01, T-01
3. Schweregrad: Hoch, Mittel, Niedrig
4. Regel-ID aufsteigend
5. Pfad alphabetisch, dann Zeile aufsteigend

Die ersten 10 Findings ausführlich, alle weiteren als Kurzliste (Schlüssel, Fundstelle, ein Satz).

## 7. Report

Erstelle den Report exakt nach `assets/report-vorlage.md`. „Was bereits gut gelöst ist“: bis zu 4 Regeln mit ✅, je ein Satz mit konkretem Bezug zum Code.
