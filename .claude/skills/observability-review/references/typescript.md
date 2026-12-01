# TypeScript (OTS)

## OTS-01 Unbehandelte Rejections erfassen
Globale Handler melden unbehandelte Fehler: im Browser `window.addEventListener('unhandledrejection', …)` bzw. über das Fehlertracking, in Node `process.on('unhandledRejection')` und `uncaughtException` mit Log und kontrolliertem Beenden.

## OTS-02 Node-Backend: Logging und Kontext
Strukturierter Logger (z. B. pino) mit Request-ID je Anfrage über `AsyncLocalStorage`; OpenTelemetry-SDK für Traces, wo mehrere Dienste beteiligt sind.

## OTS-03 Timeouts für `fetch`
`fetch` hat keinen Standard-Timeout. Aufrufe mit `AbortSignal.timeout(ms)` bzw. `AbortController` begrenzen und Timeouts als eigene Fehlerart erkennbar machen.

## OTS-04 Node-Backend: Health und Shutdown
Health-Endpunkte für Liveness und Readiness; bei `SIGTERM` keine neuen Verbindungen annehmen, laufende Anfragen beenden (`server.close()`), danach Ressourcen schließen.

## OTS-05 Konfiguration beim Start validieren
`process.env` bzw. `import.meta.env` beim Start mit einem Schema (z. B. Zod) prüfen und bei Fehlern sofort mit klarer Meldung abbrechen.
