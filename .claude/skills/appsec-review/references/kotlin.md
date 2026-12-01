# Kotlin (SKT)

## SKT-01 String-Templates in Senken
`"SELECT … WHERE id = $id"`, `"rm ${path}"` oder `ProcessBuilder("sh", "-c", "… $input")` sind Injection (S-03), auch wenn sie durch die Template-Syntax harmlos aussehen. Gilt ebenso für Exposed-`exec("…$x")`, jOOQ-`DSL.field("…$x")` und Ktor/Spring-Templates.

## SKT-02 Fail-open durch Null-Handling
Sicherheitsprüfungen dürfen bei `null` nicht still übersprungen werden. Verstoß: `user?.let { checkAccess(it, doc) }` ohne `else`-Fall, `currentUser()?.isAdmin ?: true`, `if (token != null && !valid(token))`. Erwartet: bei fehlendem Wert ablehnen (`?: throw AccessDeniedException()`).

## SKT-03 `toString()` von Data Classes
Generiertes `toString()` gibt alle Felder aus. Data Classes mit Passwörtern, Tokens, KVNR oder anderen sensiblen Feldern landen sonst über Logging oder Exception-Texte im Klartext. Fix: `toString()` überschreiben, Feld in eine `value class` mit maskiertem `toString()` kapseln oder nicht als Data Class modellieren.

## SKT-04 Polymorphe Deserialisierung
kotlinx.serialization: polymorphe Typen nur über `sealed`-Hierarchien oder explizit registrierte `SerializersModule`, keine offenen Polymorphie-Module für Eingaben. Jackson mit Kotlin-Modul: siehe SSB-06. `ignoreUnknownKeys` ist kein Sicherheitsproblem, `isLenient` auf Eingaben vermeiden.

## SKT-05 Sicherheitskontext in Coroutines
`SecurityContextHolder` und MDC sind ThreadLocal-basiert und gehen bei Dispatcher-Wechseln verloren bzw. landen im falschen Request. In WebFlux `ReactiveSecurityContextHolder` nutzen; in Spring MVC mit Coroutines den Kontext explizit weitergeben (`asContextElement()`, `MDCContext()`). Warnsignal: Berechtigungsprüfung innerhalb von `withContext(Dispatchers.IO)`.

## SKT-06 Zufallszahlen
`kotlin.random.Random` und `java.util.Random` sind nicht kryptografisch. Tokens, Passwörter, Reset-Codes, Session-IDs und Nonces mit `java.security.SecureRandom` bzw. `UUID.randomUUID()` (nur als ID, nicht als Geheimnis mit hohen Anforderungen).

## SKT-07 Geteilter veränderlicher Zustand
`object`-Singletons, `companion object` oder Spring-Beans mit `var`-Feldern bzw. veränderlichen Collections, die requestbezogene Daten halten, können Daten zwischen Nutzenden vermischen. Requestdaten gehören in lokale Variablen oder requestgebundene Scopes.

## SKT-08 Ktor (falls verwendet)
`install(Authentication)` und `authenticate { … }` um alle geschützten Routen; Routen außerhalb sind öffentlich. `install(CORS)` ohne `anyHost()` in Produktion. Größenlimits und Content-Negotiation für Eingaben. `StatusPages` ohne Stacktraces an Clients.
