# TypeScript

Laden, wenn `.ts`- oder `.tsx`-Dateien im Prüfumfang liegen. Teil A passt die CCD-Regeln an TypeScript an und gilt, wann immer die jeweilige CCD-Regel geprüft wird. Teil B enthält eigene Sprachregeln (T-01 bis T-09), die immer geprüft werden.

**Projektkonventionen:** `tsconfig.json` (`strict`, `noImplicitAny`, `noUncheckedIndexedAccess`), `eslint.config.*`/`.eslintrc*` (insbesondere `@typescript-eslint`-Regeln), `biome.json`, `.prettierrc`. Ist eine Regel dort bewusst abgeschaltet, gilt die Projektkonfiguration.

## Teil A · CCD-Regeln in TypeScript

- **R-01 DRY:** Auch Typen können dupliziert sein. Dieselbe Objektform an ≥ 2 Stellen von Hand gepflegt → aus einer Quelle ableiten (`Pick`, `Omit`, `Partial`, `ReturnType`, `z.infer<typeof schema>`, `typeof CONST[number]`).
- **R-02 KISS:** Zusätzliche Signale: verschachtelte Conditional- oder Mapped-Types in Anwendungscode; verschachtelte ternäre Ausdrücke; `reduce` mit mehrzeiliger Logik, wo `map`/`filter` oder eine Schleife klarer ist. **Fix-Idiom für > 4 Parameter:** ein Optionsobjekt mit Destructuring (`function create({ name, role, active }: CreateUserInput)`). Ausnahme: Typ-Gymnastik in Bibliotheks- oder Infrastrukturcode mit Typ-Tests.
- **R-04 Komposition:** Klassenhierarchien sind selten nötig; Komposition über Funktionen, Objekte und Interfaces bevorzugen.
- **R-05 IOSP:** Array-Methoden (`map`, `filter`, `find`) und eingebaute APIs zählen als Operation, nicht als Integration.
- **O-04 Benennung:** Variablen und Funktionen `camelCase`, Typen, Interfaces, Klassen und React-Komponenten `PascalCase`, `UPPER_SNAKE_CASE` nur für echte Konstanten auf Modulebene. Kein `I`-Präfix für Interfaces und keine Typpräfixe im Namen (`strName`, `arrItems`), außer die Projektkonvention verlangt es. Boolesche Werte mit `is`/`has`/`can`/`should`. Dateinamen einheitlich (z. B. `kebab-case.ts`, Komponenten `PascalCase.tsx`).
- **O-05 Kommentare:** JSDoc mit Typangaben (`@param {string} name`) wiederholt die Signatur und ist Rauschen. JSDoc, die Bedeutung, Einheiten oder Randfälle erklärt, ist kein Verstoß.
- **Y-02 DIP:** Fachfunktionen importieren Infrastruktur direkt (`fetch`, eine globale `axios`-Instanz, `localStorage`, Datenbank-Client) → Abhängigkeit als Parameter oder über einen kleinen Port übergeben.
- **Y-05 Information Hiding:** Nur exportieren, was außen gebraucht wird. In Klassen `private`/`#feld` und `readonly`. Intern veränderliche Arrays nach außen als `readonly T[]`.
- **G-03 Law of Demeter:** Optional Chaining über DTOs und API-Antworten fällt unter die Ausnahme „reine Datenklassen“.
- **B-01 YAGNI:** Generische Typparameter, die nur mit einem Typ verwendet werden; ungenutzte Exports (belegbar z. B. über `knip` oder `ts-prune`); Optionen in Optionsobjekten, die niemand setzt.

## Teil B · Sprachregeln

Überschneidet sich ein Problem mit einer CCD-Regel, melde es unter der Sprachregel, wenn diese es genauer benennt, und verweise in der Prüfliste der CCD-Regel darauf.

### T-01 · Typsicherheit nicht umgehen
- **Signale:** `any` (explizit oder implizit); `as`-Casts, die eine Prüfung ersetzen (`data as User`); Non-Null-Assertion `!`; `// @ts-ignore`; doppelte Casts `as unknown as X`.
- **Fix:** `unknown` plus Narrowing (Type Guard, `in`, `instanceof`, Schema-Validierung); `satisfies` statt `as`, wenn nur die Form geprüft werden soll; `@ts-expect-error` mit Begründung, wo eine Unterdrückung unvermeidbar ist.
- **Ausnahme:** Grenzen zu untypisierten Bibliotheken, gekapselt an einer Stelle; `as const`.

### T-02 · Fachlichkeit im Typsystem ausdrücken
- **Signale:** Objekttypen mit vielen optionalen Feldern, von denen je nach Zustand nur einige gelten; boolesche Zustandsflags (`isLoading`, `isError`, `isSuccess`) nebeneinander; `string` oder `number`, wo nur wenige Werte erlaubt sind; IDs verschiedener Entitäten als austauschbarer `string`.
- **Fix:** Discriminated Union (`{ status: 'loading' } | { status: 'error'; error: Error } | { status: 'success'; data: T }`); String-Literal-Union; bei Verwechslungsgefahr Branded Types (`type PatientId = string & { readonly __brand: 'PatientId' }`).
- **Ausnahme:** Typen, die ein externes Format eins zu eins abbilden.

### T-03 · Unveränderlichkeit bevorzugen
- **Signale:** `var`; `let`, wo `const` reicht; Mutation von Parametern oder importierten Objekten; `push` in eine leere Liste in einer Schleife, wo `map`/`filter` passt.
- **Fix:** `const`, `readonly`, `ReadonlyArray`, `as const`; neue Objekte per Spread oder `structuredClone` statt Mutation.
- **Ausnahme:** lokale Akkumulatoren in kurzen, klar abgegrenzten Schleifen; performancekritischer Code mit Messung (R-03).

### T-04 · Null, undefined und Kontrollfluss
- **Signale:** `||` für Default-Werte, wo `0`, `''` oder `false` gültig sind; tiefe `&&`-Ketten statt Optional Chaining; verschachtelte `if`s statt Guard Clauses; `switch` über eine Union ohne Exhaustiveness-Prüfung; uneinheitliche Verwendung von `null` und `undefined` für dieselbe Bedeutung.
- **Fix:** `??` und `?.`; Early Return; `default: { const _exhaustive: never = value; throw new Error(...) }`; eine Konvention für „kein Wert“ (meist `undefined`).

### T-05 · Asynchroner Code lesbar
- **Signale:** `.then()`-Ketten mit verschachtelten Callbacks, wo `async`/`await` klarer ist; Mischung beider Stile in einer Funktion; nicht abgewartete Promises ohne erkennbare Absicht (Floating Promises); `async` ohne `await`; `new Promise` um eine API, die bereits Promises liefert.
- **Fix:** `async`/`await`; bewusstes Fire-and-forget mit `void promise` kennzeichnen; überflüssiges `async`/`new Promise` entfernen.

### T-06 · Module und öffentliche Schnittstellen
- **Signale:** gemischte Default- und Named-Exports ohne Konvention; zirkuläre Imports; Barrel-Dateien (`index.ts`), die ganze Ordner re-exportieren und dadurch Abhängigkeiten verschleiern; exportierte Funktionen ohne expliziten Rückgabetyp, deren abgeleiteter Typ unhandlich oder instabil ist; tiefe relative Importpfade (`../../../../`), obwohl Pfad-Aliase konfiguriert sind.
- **Fix:** einheitlich Named Exports (sofern das Projekt nichts anderes festlegt); Abhängigkeitsrichtung klären; explizite Rückgabetypen für exportierte API; Pfad-Aliase nutzen.
- **Ausnahme:** Default-Exports, die ein Framework verlangt (z. B. Seiten- oder Konfigurationsdateien).

### T-07 · Enums und Konstanten
- **Signale:** numerische `enum`s; `enum` neben gleichwertigen String-Unions für dasselbe Konzept; Magic Strings für Werte einer bekannten Menge.
- **Fix:** String-Literal-Union oder `as const`-Objekt mit abgeleitetem Typ (`type Role = typeof ROLES[keyof typeof ROLES]`). Wenn das Projekt `enum` konsequent nutzt, ist das eine Konvention und kein Verstoß; dann nur String-Enums.

### T-08 · Fehlerbehandlung
- **Signale:** Werfen von Strings oder Objekten statt `Error`; `catch (e)` mit Zugriff auf `e.message` ohne Narrowing; leere `catch`-Blöcke; Fehler als `null`-Rückgabe an manchen und als Exception an anderen Stellen für dieselbe Art Fehler.
- **Fix:** eigene `Error`-Unterklassen oder ein einheitlicher Result-Typ; `catch (e: unknown)` mit `instanceof Error`; Fehler behandeln oder mit Kontext weiterwerfen (`new Error('…', { cause: e })`).

### T-09 · Klassen und Namespaces nur, wo sie etwas bringen
- **Signale:** Klassen ohne Zustand mit nur statischen Methoden; `namespace` in modernem Modulcode; Klassen als reine Datencontainer, wo ein `type` reicht; Getter/Setter ohne Logik.
- **Fix:** Funktionen auf Modulebene, ES-Module, Typen bzw. Interfaces für Daten.
- **Ausnahme:** Framework-Vorgaben (z. B. Angular, NestJS), Klassen mit echtem Zustand und Verhalten.
