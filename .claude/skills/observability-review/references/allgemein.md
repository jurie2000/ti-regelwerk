# Allgemeine Observability-Regeln (OB)

## OB-01 Strukturiertes Logging
In Produktion strukturierte Logs (JSON oder Schlüssel-Wert) mit einheitlichen Feldnamen; Nachrichten als feste Texte mit Parametern statt zusammengesetzter Strings, damit sie durchsuchbar und aggregierbar sind.

## OB-02 Passende Log-Level
`ERROR` = Handlungsbedarf, `WARN` = auffällig, aber behandelt, `INFO` = wichtige fachliche und Lebenszyklus-Ereignisse, `DEBUG` = Details. Erwartbare Fachfehler (Validierung, 404) nicht als `ERROR` mit Stacktrace. Kein Log-and-throw, bei dem derselbe Fehler auf mehreren Ebenen geloggt wird.

## OB-03 Fehler nicht verschlucken
Keine leeren `catch`-Blöcke, kein `catch` mit stiller Rückgabe von `null` oder Default-Werten in Kernprozessen, keine verlorene Ursache beim Weiterwerfen. Jeder unerwartete Fehler wird genau einmal mit Kontext geloggt bzw. gemeldet, idealerweise an der Systemgrenze.

## OB-04 Kontext und Korrelation in Logs
Logs enthalten fachliche Bezugs-IDs (z. B. Vorgangs-, Auftrags- oder Nachrichten-ID) und eine Korrelations- bzw. Trace-ID, die über MDC/Async-Context automatisch mitläuft. Keine sensiblen Inhalte (siehe appsec-review).

## OB-05 Metriken für Kernprozesse
Für Kernprozesse Durchsatz, Fehlerrate und Dauer (RED), für Ressourcen Auslastung und Sättigung; zusätzlich fachliche Zähler (z. B. verarbeitete Rezepte, fehlgeschlagene Übermittlungen). Labels mit niedriger Kardinalität, keine Nutzer-, Patienten- oder Request-IDs als Label.

## OB-06 Verteiltes Tracing
Trace-Kontext (W3C `traceparent`) wird über HTTP und Messaging weitergegeben; ausgehende Clients sind instrumentiert. Standard bevorzugt OpenTelemetry bzw. eine kompatible Brücke.

## OB-07 Health, Liveness und Readiness getrennt
Liveness prüft nur, ob der Prozess selbst funktioniert (keine externen Abhängigkeiten, sonst Neustart-Kaskaden). Readiness prüft, ob der Service Anfragen bedienen kann (inkl. kritischer Abhängigkeiten). Probes sind in den Deployment-Manifesten eingetragen.

## OB-08 Timeouts für jeden externen Aufruf
HTTP-, Datenbank-, Messaging- und sonstige Netzwerkaufrufe haben Verbindungs- und Lese-Timeouts. Viele Clients warten standardmäßig unbegrenzt.

## OB-09 Retries begrenzt und sicher
Retries nur für vorübergehende Fehler und idempotente Operationen, mit Höchstzahl, exponentiellem Backoff und Jitter. Keine Retry-Schichten übereinander (Client und Aufrufer), die sich multiplizieren.

## OB-10 Kontrolliertes Verhalten bei Ausfällen
Instabile Abhängigkeiten hinter Circuit Breaker oder Bulkhead; definiertes Fallback oder klare Fehlermeldung. Nicht verarbeitbare Nachrichten landen in einer Dead-Letter-Queue statt endlos wiederholt zu werden.

## OB-11 Konfiguration validiert, Fail-fast
Pflichtkonfiguration wird beim Start geprüft; fehlende oder ungültige Werte verhindern den Start mit klarer Meldung, statt später im Betrieb zu scheitern.

## OB-12 Betrieb dokumentiert
Hinweise für den Betrieb liegen im Repo oder sind verlinkt: wichtige Metriken und Alarme, typische Fehlerbilder, Runbook für Kernabhängigkeiten. Dashboards und Alarme idealerweise als Code.
- **Schweregrad:** fehlend = Niedrig.
