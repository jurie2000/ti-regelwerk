# Hintergrund zum Skill „clean-code-review“

Diese Datei ist für Menschen. Sie wird in `SKILL.md` nicht referenziert und vom Agenten daher nicht geladen. Sie enthält Begründungen, Quellen und Designentscheidungen, die zum Verständnis und zur Pflege des Skills dienen, aber das Prüfergebnis nicht beeinflussen.

## Zweck und Fokus

Der Skill bewertet Code nach den Graden des CCD-Wertesystems. Schwerpunkte: zu komplizierter Code, schlechte Struktur und Benennung, unnötige Kommentare.

Prozesse, CI, Coverage und Repo-Artefakte werden bewusst nicht bewertet, weil sie aus Code nicht ableitbar sind und sonst geraten werden müsste.

## Quelle

Clean Code Developer Initiative, https://clean-code-developer.de/die-grade/ (Auswertung vom 30.11.2026), in eigenen Worten zusammengefasst. Ergänzungen aus „Clean Code“ (R. C. Martin) sind unten gekennzeichnet.

Herkunft einzelner Aussagen:
- **(CCD):** R-02 „zu mächtige Typen“; R-05 „10, 20 oder 30 Zeilen fühlen sich nicht gut an“; O-04 „Konvention konsequent einhalten“ und „laengeInMM“; O-05 Leitidee, „Ersatz für einen guten Namen“, „Überschrift → Extract Method“; B-01 „bei Zweifel gegen den Aufwand“; Y-02 Konstruktorinjektion im gelben Grad; Y-03 „verhält sich wie“; Y-04 Command Query Separation; Y-05 implizite Schnittstelle; G-03 erlaubte Aufrufziele und `config.Pages.Margins.Left`.
- **(Ergänzung, Clean Code):** O-05 auskommentierter Code, Änderungsprotokolle, Banner, TODO ohne Begründung, Erläuterung komplexer Muster.

## Warum die Regeln gelten

- **R-01 DRY:** Jede Doppelung begünstigt Inkonsistenzen und Fehler.
- **R-02 KISS:** Verständlicher Code ist Voraussetzung für Wandelbarkeit; die einfachste funktionierende Lösung hat Vorrang.
- **R-03 Premature Optimization:** Optimierter Code ist oft unlesbar; Optimierung ohne Anforderung und Messung kostet Aufwand ohne Nutzen.
- **R-04 Komposition vor Vererbung:** Komposition fördert lose Kopplung und Testbarkeit; Vererbung koppelt an Details der Oberklasse.
- **R-05 IOSP:** Gemischte Methoden verschleiern, wie das Gesamtverhalten entsteht, und wachsen unbegrenzt.
- **O-01 SLA:** Gemischte Abstraktionsebenen erschweren es, Wesentliches von Details zu trennen. Bild: Klasse wie ein Zeitungsartikel.
- **O-02 SRP:** Eine Klasse mit einer Aufgabe ist verständlicher; Änderungen bleiben lokal.
- **O-03 SoC:** Ohne Trennung der Belange ist Code schwer zu verstehen, zu testen und zu erweitern.
- **O-04 Benennung:** Code wird häufiger gelesen als geschrieben.
- **O-05 Kommentare:** Ein Kommentar ist oft ein Hinweis, dass der Code noch verbessert werden kann. Kommentiert wird nicht was, sondern warum. Auskommentierten Code bewahrt die Versionskontrolle auf.
- **B-01 YAGNI:** Was niemand braucht, hat keinen Wert; vorauseilende Flexibilität erzeugt Aufwand und spröden Code.
- **Y-01 ISP:** Ein Client soll nicht von Details abhängen, die er nicht braucht.
- **Y-02 DIP:** Isoliertes Testen setzt voraus, dass High-Level-Klassen nicht an konkrete Low-Level-Klassen gebunden sind.
- **Y-03 LSP:** Subtypen müssen sich wie ihr Basistyp verhalten; Verstöße sind fast immer reale Fehlerquellen.
- **Y-04 Least Astonishment:** Überraschendes Verhalten stört den Arbeitsfluss und führt zu Fehlern.
- **Y-05 Information Hiding:** Je mehr Details außen sichtbar sind, desto enger die Kopplung.
- **G-01 OCP:** Neue Anforderungen sollen ohne Änderung bestehender, getesteter Klassen umsetzbar sein.
- **G-02 Tell, don't ask:** Objekte sollen Verhalten besitzen, statt Zustand zur Entscheidung durch Fremde preiszugeben.
- **G-03 Law of Demeter:** Ketten über mehrere fremde Objekte erzeugen enge Kopplung („Don't talk to strangers“).

## Designentscheidungen

- **Nur YAGNI aus Blau:** Die übrigen Bausteine (Entwurf, Komponenten, Auslieferung, Iterationen, Test first) betreffen Architektur und Prozess und sind aus einzelnem Code nicht verlässlich prüfbar. YAGNI gehört zum Fokus „zu kompliziert“.
- **Schwarz und Weiß entfallen:** Sie enthalten keine eigenen Regeln.
- **Gelb/Grün nur bei ≥ 80 % in Rot und Orange:** Grundlegende Probleme sollen zuerst behoben werden; SOLID-Details sind vorher zweitrangig.
- **Max. 10 ausführliche Findings:** Sonst geht das Wesentliche unter.
- **Keine erfundene Kritik:** Künstliche Kritik entwertet die echten Funde.
- **Positive Befunde:** Machen den Report glaubwürdig.

## Festlegungen für reproduzierbare Ergebnisse (gegenüber Vorversion)

Die Vorversion enthielt Richtwerte und Ermessensbegriffe. Für konsistente Bewertungen über mehrere PRs wurden sie fixiert. Werte bei Bedarf anpassen:

| Punkt | Vorher | Jetzt |
|---|---|---|
| Status 🟡/🔴 | „einzelne“ / „systematisch oder schwerwiegend“ | 1–2 Verstöße / ≥ 3 oder Schweregrad Hoch |
| Schweregrad | qualitativ | Anzahl Vorkommen bzw. Überschreitung des Schwellenwerts |
| Richtwerte | „Kontext entscheidet“ | feste Schwellenwerte, Abweichung nur über benannte Ausnahme |
| DRY | „ab ca. 5 Zeilen“ | ab 5 Zeilen; Literale ab 3 Stellen |
| Vererbungstiefe | „2 bis 3 Ebenen“ | > 2 eigene Ebenen |
| IOSP | „10, 20 oder 30 Zeilen“, „mehrere“ Aufrufe | > 20 Zeilen; ≥ 2 eigene Aufrufe; Ausnahme ≤ 5 Zeilen |
| 80 %-Schwelle | Richtwert | feste Bedingung, ungerundet |
| Kommentare | Teil von O-04 | eigene Regel O-05 (eigener Status) |
| PR-Umfang | nicht definiert | nur Diff-Zeilen, Kontext aus umschließender Methode/Klasse |
| Sortierung | Grad, dann Fokus | vollständige Kette bis Pfad/Zeile |
| Wiedererkennung | F-Nummern je Report | zusätzlich Schlüssel `Regel-ID · Pfad · Symbol` |
| „Nicht anwendbar“ | Beispiel | pro Regel festgelegt |
| YAGNI „ungenutzt“ | „Referenzen prüfen“ | nur bei belegbarer Nichtverwendung |

## Sprachdateien Kotlin und TypeScript

Ergänzt, weil die CCD-Grade sprachneutral sind, in Kotlin- und TypeScript-Code aber viele Lesbarkeitsprobleme sprachspezifisch sind (`!!`, verschachtelte Scope-Funktionen, `any`, Casts, numerische Enums).

- **Teil A (Anpassungen):** präzisiert Signale, Ausnahmen und Fix-Idiome bestehender CCD-Regeln, z. B. Safe-Call-Ketten über DTOs als Ausnahme bei G-03, Typduplikation als Fall von R-01. Keine neuen Regeln, damit die CCD-Erfüllungsgrade vergleichbar bleiben.
- **Teil B (Sprachregeln K-01 bis K-09, T-01 bis T-09):** decken ab, was keine CCD-Regel erfasst. Eigener Bereich „Sprache“, damit Bedingung G und die Rot/Orange-Werte unverändert bleiben.
- **Sortierung:** Sprache steht nach Orange, weil Gelb und Grün nur unter Bedingung G geprüft werden und Sprachregeln immer geprüft werden.
- **Abgrenzung:** Sicherheitsthemen (z. B. Fail-open bei Null-Handling, Prototype Pollution) gehören in den Skill `appsec-review`, Testthemen in `test-coverage-review`.

**Quellen (in eigenen Worten zusammengefasst):** Kotlin Coding Conventions (kotlinlang.org), detekt-Regelsätze, typescript-eslint-Konfigurationen `strict` und `stylistic`, TypeScript Handbook.
