# Spring Boot (OSB)

## OSB-01 Actuator-Health mit Probes
`management.endpoint.health.probes.enabled=true` (auf Kubernetes automatisch aktiv) und Probes auf `/actuator/health/liveness` bzw. `/readiness` verdrahtet. Kritische Abhängigkeiten über eigene `HealthIndicator` in die Readiness-Gruppe, nicht in Liveness. Zugriffsschutz der Actuator-Endpunkte siehe appsec-review (SSB-04).

## OSB-02 Micrometer-Metriken
Kernprozesse mit `@Timed`, `@Observed` oder der Observation API instrumentiert; eigene Metriken über `MeterRegistry` mit festen, niedrig-kardinalen Tags. Gemeinsame Tags wie `application` gesetzt.

## OSB-03 Tracing und Korrelation
Micrometer Tracing mit OpenTelemetry- oder Brave-Bridge. Trace- und Span-ID erscheinen in den Logs (ab Boot 3.2 über `logging.pattern.correlation` automatisch). `RestClient`, `WebClient` und `RestTemplate` über die von Spring bereitgestellten Builder erzeugen, sonst fehlt die automatische Instrumentierung.

## OSB-04 Strukturierte Logs
Ab Spring Boot 3.4 `logging.structured.format.console` (z. B. `ecs` oder `logstash`) bzw. eine entsprechende Logback-Konfiguration für Produktion.

## OSB-05 Zentrale Fehlerabbildung mit genau einem Log
`@ControllerAdvice` loggt unerwartete Fehler einmal mit Kontext als `ERROR` und erwartbare Fehler (Validierung, nicht gefunden) höchstens als `INFO`/`WARN` ohne Stacktrace. Controller und Services loggen dieselben Fehler nicht zusätzlich.

## OSB-06 Timeouts und Resilienz für Clients
Verbindungs- und Lese-Timeouts für `RestClient`/`RestTemplate`/`WebClient` explizit setzen (z. B. über `ClientHttpRequestFactory` oder die HTTP-Client-Properties der jeweiligen Boot-Version). Retries und Circuit Breaker über Resilience4j oder Spring Retry mit dokumentierter Konfiguration.

## OSB-07 Graceful Shutdown
Graceful Shutdown aktiv (ab Spring Boot 3.4 Standard, davor `server.shutdown=graceful`) mit passendem `spring.lifecycle.timeout-per-shutdown-phase`; Message-Listener stoppen vor dem Schließen der Verbindungen.

## OSB-08 Scheduler und Jobs sichtbar
`@Scheduled`-Methoden und Batch-Jobs loggen Start, Ende, Dauer und Ergebnis (Anzahl, Fehler) und haben eine Metrik für letzte erfolgreiche Ausführung. Bei mehreren Instanzen ist Mehrfachausführung verhindert (z. B. ShedLock) oder bewusst erlaubt.
