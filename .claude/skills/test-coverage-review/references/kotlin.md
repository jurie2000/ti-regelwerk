# Kotlin (KT)

## KT-01 Testframework und Lesbarkeit
JUnit 5 oder Kotest konsequent einsetzen, nicht gemischt ohne Grund. Testnamen mit Backticks als Satz (`` fun `lehnt Bestellung ohne Positionen ab`() ``). Assertions mit AssertJ, Kotest-Matchern oder Strikt statt nackter `assertTrue`.

## KT-02 Mocking-Bibliothek passend zu finalen Klassen
Kotlin-Klassen sind standardmäßig `final`. Bevorzugt MockK (`mockk`, `every`, `coEvery`, `verify`). Mit Spring: `springmockk` (`@MockkBean`). Mockito nur mit `mockito-kotlin` und Inline-Mockmaker.
Verstoß: Klassen werden nur für Tests `open` gemacht.

## KT-03 Null-Safety-Pfade
Jeder nullable Parameter/Rückgabewert in Fachlogik (`String?`, `?.let`, `?:`) hat einen Test für den `null`-Fall. `!!` in Produktivcode ist ein Hinweis auf einen ungetesteten Fehlerpfad (A-05).

## KT-04 Data Classes und Invarianten
Generiertes `equals`/`hashCode`/`copy` nicht testen. Getestet werden `init { require(...) }`-Invarianten, Factory-Funktionen und Value-Class-Validierung (`@JvmInline value class`) mit gültigen und ungültigen Werten.

## KT-05 Coroutines und Flow
`runTest` aus `kotlinx-coroutines-test`, keine `runBlocking` mit echten Delays. Dispatcher injizieren statt `Dispatchers.IO` hart zu verdrahten; im Test `StandardTestDispatcher`/`UnconfinedTestDispatcher`. Flows mit Turbine oder `toList()` testen. Fehlerfälle: Exception im Flow, Abbruch (Cancellation), Timeout.

## KT-06 Sealed Classes und `when`
Jeder Zweig eines `when` über eine `sealed`-Hierarchie oder ein `enum` hat einen Test. Ein `else`-Zweig über sealed Typen ist ein Testbarkeits-Warnsignal, weil neue Subtypen still in `else` landen.

## KT-07 Extension- und Top-Level-Funktionen
Reine Extension-Funktionen sind einfach testbar und sollen Unit-Tests haben. Extensions auf Framework-Typen mit Seiteneffekten sind schwer zu mocken (statisch); Logik daraus in injizierbare Klassen verschieben.

## KT-08 Coverage-Tool richtig konfiguriert
Kover oder JaCoCo (≥ 0.8.x mit Kotlin-Filtern). Ausschlüsse für generierten Code, `main`, DTOs. Hinweis: `inline`-Funktionen, `data class`-Methoden und Default-Argument-Synthetics verzerren Zahlen; vor Bewertung prüfen, ob die Filter aktiv sind.

## KT-09 `object` und `companion object`
Zustandsbehaftete `object`-Singletons und Logik in `companion object` sind schwer zu ersetzen und erzeugen Test-Kopplung. Fix: Interface + Implementierung per Konstruktor injizieren. Ausnahme: zustandslose Konstanten und reine Factory-Funktionen.
