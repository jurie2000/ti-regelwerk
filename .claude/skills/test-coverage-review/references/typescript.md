# TypeScript (TS)

## TS-01 Typen ergänzen Tests, ersetzen sie nicht
`strict: true` (inkl. `strictNullChecks`, `noUncheckedIndexedAccess` empfohlen). Nicht testen, was der Compiler garantiert (z. B. „Funktion akzeptiert nur string“). Getestet wird Laufzeitverhalten: Logik, Grenzwerte, Fehlerpfade.

## TS-02 Laufzeitvalidierung an Systemgrenzen
Typen verschwinden zur Laufzeit. API-Antworten, `localStorage`, URL-Parameter, Formulardaten und Umgebungsvariablen werden validiert (z. B. Zod, Valibot) und diese Validierung ist mit ungültigen Daten getestet. Verstoß: `as ApiResponse` auf ungeprüftes JSON ohne Test des Fehlerfalls.

## TS-03 Keine Typ-Abkürzungen in Tests, die Fehler verstecken
Kein `any`, kein `as unknown as X` und kein `// @ts-ignore` in Tests, um Mocks passend zu machen; Mocks typisieren (`vi.mocked(fn)`, `jest.Mocked<T>`, `Partial<T>` mit Factory). Sonst bemerken Tests Signaturänderungen nicht.

## TS-04 Typ-Tests für öffentliche Typen
Bibliotheken, SDKs und komplexe Generics/Utility-Typen haben Typ-Tests (`expectTypeOf` in Vitest, `tsd`, `@ts-expect-error` für unerwünschte Fälle).
Nicht anwendbar bei Anwendungen ohne exportierte Typ-API.

## TS-05 Discriminated Unions vollständig
Jeder Fall einer Union/eines Enums in `switch`/Mappings hat einen Test; im Produktivcode sichert ein `never`-Exhaustiveness-Check neue Fälle ab. Fehlender Check = Testbarkeits-Warnsignal.

## TS-06 Testrunner- und Coverage-Konfiguration
Vitest oder Jest mit Coverage-Provider `v8` oder `istanbul`, Schwellen in der Config (`coverage.thresholds` bzw. `coverageThreshold`), damit die CI bei Unterschreitung fehlschlägt. Ausschlüsse: reine Typdateien (`*.d.ts`, `types.ts`), Barrel-Dateien (`index.ts` nur mit Re-Exports), Stories, generierter API-Code. Fehlende Schwellen = Niedrig.

## TS-07 Zeit und Timer
`vi.useFakeTimers()`/`jest.useFakeTimers()` und `setSystemTime` für Datumslogik, Debounce, Polling und Timeouts; Timer nach jedem Test zurücksetzen. Datumsberechnungen mit Zeitzonen explizit testen (A-04).

## TS-08 Abhängigkeiten injizieren statt Module mocken
Bevorzugt Abhängigkeiten als Parameter/Konstruktorargument übergeben. `vi.mock('../pfad')`/`jest.mock` ist erlaubt für echte Systemgrenzen, aber flächendeckendes Modul-Mocking eigener Dateien koppelt Tests an die Ordnerstruktur und ist ein Warnsignal für A-10.
