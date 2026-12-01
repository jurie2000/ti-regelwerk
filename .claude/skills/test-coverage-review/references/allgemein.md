# Allgemeine Testregeln (A)

## A-01 Abdeckungsschwellen
Standard, sofern das Projekt nichts festlegt: **Line ≥ 80 %, Branch ≥ 70 %** für Fachlogik; geänderter Code im PR ≥ 80 % (Diff-Coverage).
Ausnahmen: generierter Code, DTOs ohne Logik, Konfigurationsklassen, `main`/Bootstrap, reine Typdateien. Diese sollten im Coverage-Tool ausgeschlossen sein; fehlen die Ausschlüsse, ist die Gesamtzahl verzerrt (als Niedrig melden).
Warum: Branch-Coverage zeigt, ob Entscheidungen getestet sind; Line-Coverage allein übersieht nicht genommene `else`-Zweige.

## A-02 Testpyramide
Viele schnelle Unit-Tests, weniger Integrationstests, wenige E2E-Tests. Verstoß: E2E- oder Full-Context-Tests prüfen Logik, die ein Unit-Test billiger und präziser prüfen könnte.

## A-03 Jede Fachlogik hat Tests
Jede öffentliche Methode mit Verzweigung oder Berechnung in Domäne/Service/Hook/Util hat mindestens einen direkten Test.
Ausnahmen: triviale Getter/Setter, reine Delegation ohne Logik.

## A-04 Edge Cases
Prüfe für jede kritische Einheit, welche dieser Fälle zutreffen und getestet sind:
- `null`, leer (`""`, `[]`, `{}`), Whitespace
- Grenzwerte: 0, 1, -1, Min/Max, genau auf der Grenze und ±1 (Off-by-one)
- ungültige Eingaben, falsches Format, zu lange Strings, Sonderzeichen/Unicode
- Dubletten, Reihenfolge, sehr große Mengen, Pagination (erste/letzte/leere Seite)
- Zeit: Zeitzonen, Sommerzeit, Monatsende, Schaltjahr, Mitternacht
- Geld/Dezimal: Rundung, Währung, `BigDecimal`-Skalierung
- Nebenläufigkeit, Idempotenz (doppelter Aufruf, Retry)
- Berechtigungen: anonym, falsche Rolle, fremde Ressource
Nicht jeder Fall ist überall relevant; melde nur Fälle, die zur Einheit passen.

## A-05 Fehlerpfade
Exceptions, Validierungsfehler, Timeouts, nicht erreichbare Abhängigkeiten und Rollbacks sind getestet. Es wird geprüft, *welcher* Fehler mit *welcher* Meldung/welchem Code entsteht, nicht nur, dass „irgendein“ Fehler kommt.

## A-06 Ein Verhalten pro Test, sprechende Namen
Ein Test prüft ein Verhalten; der Name beschreibt Situation und Erwartung (`should reject negative amount`, `` `lehnt negativen Betrag ab` ``). Struktur Arrange–Act–Assert bzw. Given–When–Then.

## A-07 Aussagekräftige Assertions
Jeder Test hat mindestens eine Assertion auf das fachliche Ergebnis. Verstöße: Tests ohne Assertion, nur `assertNotNull`, nur `verify(mock).call()` ohne Ergebnisprüfung, `expect(x).toBeTruthy()` wo ein konkreter Wert bekannt ist, auskommentierte oder `@Disabled`/`.skip`-Tests ohne Begründung.

## A-08 Determinismus
Keine echte Systemzeit, kein ungeseedeter Zufall, kein `Thread.sleep`/`setTimeout` als Synchronisation, keine Abhängigkeit von Testreihenfolge, Netzwerk oder lokaler Umgebung. Stattdessen injizierte Uhr, Fake-Timer, Awaitility/`waitFor`.

## A-09 Mocking an Systemgrenzen
Gemockt werden externe Systeme (HTTP, Messaging, Uhr, Dateisystem), nicht die eigenen Domänenobjekte. Warnsignale: mehr Mock-Setup als Testlogik, Mocks, die Mocks zurückgeben, Tests, die nach jedem Refactoring brechen.

## A-10 Testbarkeit des Designs
Abhängigkeiten werden über den Konstruktor übergeben; keine versteckten Statics/Singletons; Seiteneffekte liegen am Rand, Logik in reinen Funktionen. Zeit, Zufall und IDs sind injizierbar.

## A-11 Testdaten
Testdaten entstehen über Builder/Factories/Fixtures mit sinnvollen Defaults; jeder Test setzt nur die für ihn relevanten Felder. Keine geteilten, veränderlichen Testdaten zwischen Tests.

## A-12 Integration und E2E
Integrationen mit DB, Queue und externen APIs haben mindestens einen realistischen Integrationstest. E2E deckt nur die wichtigsten Nutzerabläufe ab. Für Service-zu-Service-Schnittstellen sind Contract-Tests (Spring Cloud Contract, Pact) sinnvoll, wenn Teams getrennt deployen.
Optional, als Empfehlung: Mutation-Testing (PIT für JVM, Stryker für TS) für kritische Module.
