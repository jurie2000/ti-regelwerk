# Playbook: Ablauf eines Test-Reviews

Arbeite die Phasen in dieser Reihenfolge ab. Jede Phase beantwortet feste **Testfragen (TF)**; die Antworten landen im Report-Abschnitt „Antworten auf die Testfragen“.

## Phase 1 – Überblick verschaffen

1. Stack erkennen (Build-Dateien, `package.json`, `tsconfig.json`) und Regeldateien laden (SKILL.md, Abschnitt 2).
2. Testordner und Namenskonventionen erfassen: `src/test/kotlin`, `src/test/java`, `src/integrationTest`, `*.test.ts(x)`, `*.spec.ts(x)`, `__tests__/`, `e2e/`, `playwright/`, `cypress/`.
3. Testwerkzeuge erfassen: JUnit 5, Kotest, MockK, Mockito, AssertJ, Testcontainers, WireMock, Jest, Vitest, React Testing Library, MSW, Playwright, Cypress, PIT, Stryker.

- **TF-1** Welche Testarten gibt es (Unit, Integration, Contract, E2E) und wo liegen sie?
- **TF-2** Wie ist das Verhältnis der Testarten (grob gezählt)? Entspricht es einer Pyramide oder einem Eiswaffel-Antipattern (viele E2E, wenig Unit)?

## Phase 2 – Abdeckung messen

1. Coverage-Reports suchen oder erzeugen (SKILL.md, Abschnitt 4).
2. Line- und Branch-Coverage gesamt und pro Modul/Paket erfassen.
3. Die 5 kritischsten Klassen/Dateien mit der niedrigsten Abdeckung bestimmen. „Kritisch“ = Fachlogik, Sicherheit, Geld, Datenschutz, Datenmigration, Schnittstellen zu externen Systemen.

- **TF-3** Wie hoch sind Line- und Branch-Coverage, und liegen sie über der Schwelle?
- **TF-4** Welche kritischen Bereiche sind schlecht oder gar nicht abgedeckt?

## Phase 3 – Lücken in der Fachlogik suchen

Gehe für jede kritische öffentliche Methode bzw. Komponente die Edge-Case-Checkliste aus A-04 durch und prüfe, welche Fälle ein Test abdeckt.

- **TF-5** Sind Happy Path, Fehlerpfade und Grenzwerte getestet?
- **TF-6** Werden Exceptions, Validierungsfehler und HTTP-Fehlercodes geprüft?
- **TF-7** Ist jede Verzweigung (`if`, `when`, `switch`, ternär, Early Return) von mindestens einem Test durchlaufen?

## Phase 4 – Testqualität prüfen

Stichprobe: mindestens 10 Tests oder alle Tests im PR-Diff.

- **TF-8** Würden die Tests einen echten Fehler finden (sinnvolle Assertions, nicht nur „läuft ohne Exception“)? Optional: Mutation-Score aus PIT/Stryker.
- **TF-9** Sind die Tests deterministisch und unabhängig (keine echte Zeit, kein Zufall ohne Seed, kein `sleep`, keine Reihenfolgeabhängigkeit)?
- **TF-10** Wird Verhalten getestet statt Implementierungsdetails? Wird nur an Systemgrenzen gemockt?

## Phase 5 – Testbarkeit des Designs prüfen

- **TF-11** Lassen sich die Kernklassen ohne Framework, Netzwerk und Datenbank instanziieren und testen (Konstruktorinjektion, keine versteckten Singletons/Statics)?
- **TF-12** Sind Zeit, Zufall, IDs und I/O injizierbar (z. B. `Clock`, `CoroutineDispatcher`, `IdGenerator`)?

## Phase 6 – Stack-spezifische Regeln anwenden

Prüfe die geladenen Stack-Regeln (SB, KT, RE, TS). Viele davon verfeinern A-Regeln; melde ein Problem nur einmal, unter der spezifischsten Regel.

## Phase 7 – Integrations- und E2E-Ebene

- **TF-13** Sind Integrationen mit Datenbank, Messaging und externen APIs realistisch getestet (Testcontainers, WireMock, MSW) statt nur gemockt?
- **TF-14** Sind die 3 bis 5 wichtigsten Nutzerabläufe durch E2E-Tests abgesichert, und nur diese?

## Phase 8 – Report und Maßnahmenplan

1. Findings bilden, bewerten, sortieren (SKILL.md, Abschnitte 5 und 6).
2. Für die Top-Findings konkrete Beispieltests schreiben, im Framework und Stil des Projekts.
3. Maßnahmenplan in drei Stufen: **Sofort** (Hoch-Findings), **Als Nächstes** (Mittel), **Später** (Niedrig sowie Infrastruktur wie Mutation-Testing oder Coverage-Gates in der CI).
