# Kotlin (OKT)

## OKT-01 Logger idiomatisch
kotlin-logging oder SLF4J mit einem Logger pro Klasse (`private val logger = KotlinLogging.logger {}` auf Dateiebene); Lambdas für Nachrichten, Exceptions als eigenes Argument (`logger.error(e) { "…" }`), damit der Stacktrace erhalten bleibt.

## OKT-02 Kontext über Coroutines tragen
MDC ist ThreadLocal-basiert. In Coroutines `MDCContext()` aus `kotlinx-coroutines-slf4j` nutzen bzw. Micrometer Context Propagation einrichten, damit Korrelations- und Trace-IDs bei Dispatcher-Wechseln erhalten bleiben.

## OKT-03 `runCatching` nicht als Schweigegebot
`runCatching { … }` ohne Auswertung von `onFailure` oder mit `getOrNull()` in Kernprozessen verschluckt Fehler (OB-03). In Coroutines zusätzlich `CancellationException` weiterwerfen.

## OKT-04 Fehlerergebnisse an der Grenze sichtbar machen
`sealed`-Ergebnistypen mit Fehlerfällen werden an der Systemgrenze (Controller, Listener) geloggt und gezählt, statt still in Standardantworten umgewandelt zu werden.

## OKT-05 Fehler in gestarteten Coroutines
Mit `launch` gestartete Top-Level-Coroutines haben einen `CoroutineExceptionHandler` oder laufen in einem Scope, dessen Fehler geloggt werden; sonst gehen Fehler verloren oder beenden den Scope unbemerkt.
