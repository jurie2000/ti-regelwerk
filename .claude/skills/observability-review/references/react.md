# React (ORE)

## ORE-01 Error Boundaries
Error Boundaries auf Routen- bzw. Feature-Ebene mit verständlicher Fallback-Oberfläche und Meldung an das Fehlertracking, damit ein Fehler nicht die ganze Anwendung leert.

## ORE-02 Fehlertracking eingerichtet
Ein Fehlertracking (z. B. Sentry) ist initialisiert, mit Release-Version und privat hochgeladenen Source Maps. Nutzerkontext nur ohne personenbezogene Daten (siehe appsec-review SRE-08).

## ORE-03 Netzwerkfehler sichtbar
Fehlgeschlagene Requests werden der Nutzerin bzw. dem Nutzer angezeigt und zentral erfasst (z. B. globaler `onError` im QueryClient), nicht in einzelnen Komponenten still abgefangen.

## ORE-04 Echte Nutzererfahrung messen
Web Vitals bzw. Real-User-Monitoring werden erfasst (z. B. `web-vitals` an ein Backend oder Monitoring-Werkzeug gemeldet).

## ORE-05 Frontend und Backend korrelieren
Requests tragen eine Trace- oder Request-ID (`traceparent` oder eigener Header), die im Fehlertracking und in Backend-Logs auftaucht.

## ORE-06 Keine Konsolen-Ausgaben als Logging
Kein `console.log` im Produktionscode; Ausgaben über eine kleine Logger-Abstraktion, die in Produktion an das Monitoring meldet oder stumm ist.
