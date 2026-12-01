# Kotlin

Laden, wenn `.kt`- oder `.kts`-Dateien im Prüfumfang liegen. Teil A passt die CCD-Regeln an Kotlin an und gilt, wann immer die jeweilige CCD-Regel geprüft wird. Teil B enthält eigene Sprachregeln (K-01 bis K-09), die immer geprüft werden.

**Projektkonventionen:** `detekt.yml`, `.editorconfig` (ktlint), `build.gradle.kts` (`allWarningsAsErrors`, `explicitApi()`). Ist eine Regel dort bewusst abgeschaltet oder abweichend konfiguriert, gilt die Projektkonfiguration.

## Teil A · CCD-Regeln in Kotlin

- **R-01 DRY:** Wiederholte `require(...)`-Prüfungen desselben Werts an ≥ 3 Stellen → `value class` mit Prüfung im `init` (siehe K-05). Wiederholte `copy(...)`-Muster → benannte Funktion auf der Data Class.
- **R-02 KISS:** Zusätzliche Signale: Scope-Funktionen verschachtelt oder > 2 verkettet (Details K-03); Operator-Überladung oder `infix` ohne naheliegende fachliche Bedeutung; `reduce`/`fold` mit mehrzeiliger Logik, wo eine Schleife oder `sumOf`/`groupBy` klarer ist. **Fix-Idiome für > 4 Parameter:** benannte Argumente und Default-Werte statt Überladungen oder Builder; bei fachlich zusammengehörigen Werten eine Data Class als Parameterobjekt. Konstruktoren von Data Classes und Spring-Beans mit Konstruktorinjektion zählen nicht zur Parametergrenze, solange O-02 nicht verletzt ist.
- **R-04 Komposition:** Klassen sind in Kotlin standardmäßig `final`. `open` oder `abstract` nur bei echter Typhierarchie. Klassen-Delegation (`class Logged(private val inner: Repo) : Repo by inner`) ist das bevorzugte Kompositionswerkzeug. Ausnahme: `open`, das ein Framework über Compiler-Plugins (`kotlin-spring`, `allopen`) erzwingt, zählt nicht.
- **R-05 IOSP:** Aufrufe der Standardbibliothek (`map`, `filter`, `let`, `require`) zählen als Operation, nicht als Integration. Zeilen in Expression Bodies zählen wie normale Zeilen.
- **O-04 Benennung:** Klassen und Typen `PascalCase`, Funktionen und Properties `camelCase`, `UPPER_SNAKE_CASE` nur für `const val` und unveränderliche Top-Level- bzw. `object`-Werte. Boolesche Properties mit `is`/`has`/`can`. Backtick-Namen nur in Tests. Datei heißt wie ihre einzige Klasse oder beschreibt das Thema ihrer Top-Level-Funktionen (`DateFormatting.kt`, nicht `Utils.kt`).
- **O-05 Kommentare:** KDoc ist API-Dokumentation und kein Verstoß, wenn sie mehr sagt als die Signatur. `@param`/`@return`, die nur den Namen wiederholen, sind Rauschen.
- **Y-02 DIP:** `object` mit Zustand oder Infrastrukturzugriff ist ein Singleton-Signal. Logik in `companion object`, die Dienste direkt aufruft, ebenso.
- **Y-05 Information Hiding:** Kleinste passende Sichtbarkeit (`private`, `internal`) statt Standard-`public`. Veränderliche Properties mit `private set`. Intern `MutableList`, nach außen `List`. Data Classes gelten als reine Datenklassen (Ausnahme der Regel).
- **G-03 Law of Demeter:** Safe-Call-Ketten (`order?.customer?.address?.city`) über Data Classes und DTOs fallen unter die Ausnahme „reine Datenklassen“. Über Fachtypen mit Verhalten zählen sie wie normale Aufrufketten.
- **B-01 YAGNI:** `open` ohne Unterklasse, Interface mit genau einer Implementierung ohne Test- oder Modulgrund, ungenutzte Default-Parameter.

## Teil B · Sprachregeln

Überschneidet sich ein Problem mit einer CCD-Regel, melde es unter der Sprachregel, wenn diese es genauer benennt, und verweise in der Prüfliste der CCD-Regel darauf.

### K-01 · Null-Safety idiomatisch nutzen
- **Signale:** `!!` ohne Begründung; Java-artige `if (x != null) { … x … }`-Kaskaden, wo `?.`, `?:` oder Smart Cast reichen; Typen nullable „zur Sicherheit“, obwohl Abwesenheit fachlich nicht vorkommt; `lateinit var` für Werte, die im Konstruktor verfügbar wären.
- **Fix:** Typ nicht-nullable machen; `?: return`/`?: throw`/`?: error("…")` als Guard Clause; `requireNotNull(x) { "…" }` mit Meldung, wo `!!` gemeint war.
- **Ausnahme:** `lateinit` für Framework-Injektion in Tests oder Android-Lifecycle; `!!` direkt nach einer Prüfung, die der Compiler nicht erkennt, mit kurzem Kommentar zum Warum.

### K-02 · Unveränderlichkeit bevorzugen
- **Signale:** `var`, wo `val` reicht; `MutableList`/`MutableMap` in öffentlichen Signaturen; Data Classes mit `var`-Properties; Collections, die erst leer angelegt und dann in einer Schleife befüllt werden, wo `map`, `associate` oder `buildList` passt.
- **Fix:** `val`, schreibgeschützte Collection-Typen, Kopie über `copy(...)`.
- **Ausnahme:** JPA-Entities, die Veränderbarkeit verlangen; lokale Akkumulatoren in klar abgegrenzten, kurzen Schleifen.

### K-03 · Scope-Funktionen gezielt einsetzen
- **Signale:** verschachtelte Scope-Funktionen; mehr als 2 verkettet; `it` in verschachtelten Lambdas, wodurch unklar ist, worauf es zeigt; unpassende Wahl (z. B. `let` nur zum Umbenennen, `apply` mit Rückgabewert-Logik, `run` statt einfacher Anweisungen); `?.let { … } ?: run { … }` als Ersatz für ein lesbares `if`/`else`.
- **Faustregel:** `let` für Transformation oder Null-Fall, `apply` zum Konfigurieren eines Objekts, `also` für Seiteneffekte wie Logging, `run`/`with` für Berechnungen auf einem Empfänger.
- **Fix:** Lambda-Parameter benennen, Kette in benannte Zwischenwerte oder eine eigene Funktion auflösen, `if`/`when` verwenden.

### K-04 · Ausdrucksstarke Sprachmittel und Standardbibliothek
- **Signale:** `if`-`else if`-Ketten, wo `when` klarer ist; Einzeiler-Funktionen mit Block-Body und `return`; manuelle Schleifen für Aufgaben der Standardbibliothek (`filter`, `map`, `sumOf`, `groupBy`, `associateBy`, `partition`, `firstOrNull`, `any`); String-Verkettung statt String-Templates; Java-Hilfsklassen (`Objects.equals`, `Collections.emptyList`, `StringUtils`) statt Kotlin-Äquivalenten.
- **Fix:** passendes Sprachmittel bzw. Standardbibliotheksfunktion.
- **Ausnahme:** Pipelines, die dadurch schwerer lesbar würden als die Schleife (R-02 hat Vorrang).

### K-05 · Fachlichkeit im Typsystem ausdrücken
- **Signale:** primitive Typen für Fachwerte mit Regeln (`String` für E-Mail, Versichertennummer, Währungsbetrag); Typ-Codes als `String`/`Int` oder Enum plus Zusatzfelder, die nur für einzelne Werte gelten; `when` über `sealed`-Typen oder Enums mit `else`-Zweig; Ergebnis-Flags (`success: Boolean, error: String?`) statt eigener Ergebnistypen.
- **Fix:** `@JvmInline value class` mit Prüfung im `init`; `sealed interface`/`sealed class` für abgeschlossene Varianten; `when` ohne `else`, damit der Compiler neue Fälle meldet.
- **Ausnahme:** Werte ohne eigene Regeln oder Bedeutung; Schnittstellen-DTOs, die ein externes Format abbilden.

### K-06 · Extension-Funktionen mit Maß
- **Signale:** Extensions auf eigene Klassen statt Methoden in der Klasse, ohne Grund (Modultrennung, optionale Abhängigkeit); breite Extensions auf `Any`, `String` oder Collections mit Fachlogik, die global in der Autovervollständigung auftauchen; öffentliche Extensions, die nur in einer Datei genutzt werden.
- **Fix:** als Methode in die Klasse verschieben; Sichtbarkeit auf `private`/`internal` reduzieren; Fachlogik in eine Fachklasse statt in `String.isValidX()`.
- **Ausnahme:** Extensions für fremde Typen (Framework, JDK), DSLs, Mapper zwischen Schichten (`fun OrderEntity.toDto()`).

### K-07 · Fehlerbehandlung idiomatisch
- **Signale:** `if (…) throw IllegalArgumentException(…)` statt `require`; `if (…) throw IllegalStateException(…)` statt `check`/`error(…)`; `runCatching { … }` oder `catch (e: Exception)`, die Fehler ohne Behandlung verschlucken (in Coroutines inklusive `CancellationException`); Mischung aus Exceptions, `null` und Result-Typen für dieselbe Art erwartbarer Fachfehler im selben Modul.
- **Fix:** `require`/`check`/`error`; erwartbare Fachfehler einheitlich als `sealed`-Ergebnis oder als Exception, nicht gemischt; Exceptions gezielt fangen.
- **Ausnahme:** Grenzen zu Frameworks, die eine bestimmte Exception erwarten.

### K-08 · Coroutines strukturiert
- **Signale:** `GlobalScope`; `runBlocking` in Produktivcode außerhalb von `main`; Callbacks oder `CompletableFuture`-Ketten in neuem Kotlin-Code, wo `suspend` passt; `launch` ohne erkennbaren Scope-Besitzer; fest verdrahtete `Dispatchers.IO` tief in Fachlogik.
- **Fix:** `suspend`-Funktionen, `coroutineScope`/`supervisorScope`, Scope vom Aufrufer bzw. Framework, Dispatcher injizieren.
- **Nicht anwendbar:** keine Coroutines im Prüfumfang.

### K-09 · Keine Java-Relikte
- **Signale:** `getX()`/`setX()`-Funktionen statt Properties; `companion object` oder `object XyzUtils` als Sammlung statischer Hilfsfunktionen statt Top-Level-Funktionen; unnötige `@JvmStatic`/`@JvmField`/`@JvmOverloads` ohne Java-Aufrufer; Semikolons; explizite Typangaben bei offensichtlich ableitbaren lokalen Variablen (`val name: String = "x"`); `Optional<T>` statt `T?`.
- **Fix:** Properties, Top-Level-Funktionen, Annotationen entfernen, Typinferenz nutzen.
- **Ausnahme:** Java-Interoperabilität mit tatsächlichen Java-Aufrufern; explizite Rückgabetypen bei öffentlicher API (erwünscht).
