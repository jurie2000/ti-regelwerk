# Kotlin (PKT)

## PKT-01 Sequences für lange Ketten über große Collections
Mehrstufige `map`/`filter`-Ketten über große Collections erzeugen Zwischenlisten; `asSequence()` verarbeitet lazy. Bei kleinen Collections sind normale Collection-Operationen schneller und lesbarer.

## PKT-02 Coroutines richtig dispatchen
Blockierende Aufrufe (JDBC, Datei-I/O, blockierende Clients) in `withContext(Dispatchers.IO)`, nicht auf `Dispatchers.Default` oder `Main`. Unabhängige Aufrufe parallel mit `async`/`awaitAll` in `coroutineScope`. Kein `runBlocking` in Request-Threads.

## PKT-03 Flows nicht vollständig sammeln
Große oder endlose Flows nicht mit `toList()` in den Speicher holen; bei langsamen Konsumenten `buffer`, `conflate` oder `debounce` bewusst einsetzen.

## PKT-04 Boxing nur auf echten Hot Paths optimieren
`IntArray`/`LongArray` statt `List<Int>`, `value class` statt Wrapper-Objekte lohnen sich nur in nachweislich heißen Schleifen mit großen Mengen. Ohne Messung kein Finding (R-03).

## PKT-05 Teure Berechnungen nicht in Property-Gettern verstecken
Berechnete Properties (`val total get() = items.sumOf { … }`) werden bei jedem Zugriff neu berechnet; in Schleifen aufgerufen entsteht unbemerkter Mehraufwand. `by lazy` für einmalige Berechnungen, mit passendem Thread-Safety-Modus.

## PKT-06 Logging ohne unnötige String-Erzeugung
Mit kotlin-logging Lambdas verwenden (`logger.debug { "Patient $id geladen" }`), damit die Nachricht nur bei aktivem Level gebaut wird.
