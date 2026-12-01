# Playbook: Ablauf eines Security-Reviews

Arbeite die Phasen in dieser Reihenfolge ab. Jede Phase beantwortet feste **Sicherheitsfragen (SF)**; die Antworten landen im Report-Abschnitt „Antworten auf die Sicherheitsfragen“.

## Phase 1 – Angriffsfläche und Datenklassen erfassen

1. Stack erkennen und Regeldateien laden (SKILL.md, Abschnitt 2).
2. Einstiegspunkte auflisten: REST/GraphQL-Controller, WebSockets, Message-Listener, Scheduler, Datei-Uploads, Webhooks, Frontend-Routen, Admin-Oberflächen, Actuator/Management-Endpunkte.
3. Vertrauensgrenzen markieren: Browser ↔ Backend, Backend ↔ externe APIs, Backend ↔ Datenbank, Service ↔ Service.
4. Datenklassen bestimmen: öffentlich, intern, personenbezogen, besonders schützenswert (Gesundheit), Zugangsdaten.

- **SF-1** Welche Einstiegspunkte sind ohne Anmeldung erreichbar?
- **SF-2** Welche sensiblen Daten verarbeitet das System, und wo fließen sie hin?

## Phase 2 – Secrets

Suche in Code, Konfiguration, Tests, Docker- und CI-Dateien nach festen Zugangsdaten. Hilfreiche Suchmuster (Treffer immer einzeln bewerten):
- Schlüsselwörter: `password`, `passwd`, `secret`, `api[_-]?key`, `token`, `private[_-]?key`, `client[_-]?secret`, `BEGIN .*PRIVATE KEY`
- Bekannte Präfixe: `AKIA`, `ghp_`, `xox[bp]-`, `sk_live_`, `eyJ` (JWT)
- Dateien: `.env*`, `application*.yml/properties`, `*.p12`, `*.jks`, `*.pem`, `docker-compose*.yml`, `.github/workflows/*`
- Prüfe `.gitignore` und, wenn Git verfügbar ist, ob Secrets in der Historie stecken (`git log -p -S '<muster>'`). Secrets in der Historie gelten als kompromittiert und müssen rotiert werden.

- **SF-3** Liegen Secrets im Repository oder in der Git-Historie?

## Phase 3 – Abhängigkeiten

1. Lockfiles prüfen (`package-lock.json`, `pnpm-lock.yaml`, `yarn.lock`, `gradle.lockfile`) und ob sie eingecheckt sind.
2. Vorhandene Scan-Ergebnisse auswerten oder, nach Zustimmung (braucht Netzwerk), ausführen: `npm audit --omit=dev`, `osv-scanner -r .`, `./gradlew dependencyCheckAnalyze`, `mvn org.owasp:dependency-check-maven:check`.
3. Für jede Hoch/Kritisch-CVE prüfen, ob der betroffene Codepfad tatsächlich genutzt wird; das bestimmt den Schweregrad.

- **SF-4** Gibt es bekannte Schwachstellen in Abhängigkeiten mit erreichbarem Codepfad?

## Phase 4 – Authentifizierung und Autorisierung

Erstelle eine **Endpunkt-Matrix**: Endpunkt · Methode · erforderliche Anmeldung · erforderliche Rolle · Objektprüfung (gehört die Ressource dem Aufrufenden?). Lücken in der Matrix sind Findings unter S-01.

- **SF-5** Ist jeder Endpunkt standardmäßig geschützt (Default Deny)?
- **SF-6** Wird bei jedem Zugriff auf eine Ressource per ID geprüft, ob sie dem Aufrufenden bzw. seinem Mandanten gehört?
- **SF-7** Sind Login, Token-Prüfung, Sessions und Passwortspeicherung sicher umgesetzt?

## Phase 5 – Datenflüsse von Quelle zu Senke

Verfolge nicht vertrauenswürdige Eingaben (Request-Parameter, Header, Body, Dateien, Nachrichten, Daten externer APIs, URL-Parameter im Frontend) bis zu gefährlichen Senken:
- SQL/JPQL/NoSQL-Queries, Shell-Befehle, Dateipfade, Template-Engines, Log-Ausgaben
- HTML-Ausgabe (`dangerouslySetInnerHTML`, `innerHTML`), `href`/`src`, Redirects
- ausgehende HTTP-Requests (SSRF), Deserialisierung, reguläre Ausdrücke

- **SF-8** Erreicht eine nicht vertrauenswürdige Eingabe eine gefährliche Senke ohne Validierung, Parametrisierung oder Encoding?

## Phase 6 – Konfiguration und Härtung

- **SF-9** Sind Debug-Funktionen, Management-Endpunkte, CORS, CSRF, Security-Header und Fehlermeldungen für Produktion sicher konfiguriert?
- **SF-10** Wird Kryptografie korrekt eingesetzt (TLS, aktuelle Algorithmen, sichere Zufallszahlen, keine Eigenbauten)?

## Phase 7 – Sensible Daten, Logging, Monitoring

- **SF-11** Landen personenbezogene Daten, Tokens oder Passwörter in Logs, URLs, Fehlermeldungen oder Analytics?
- **SF-12** Werden sicherheitsrelevante Ereignisse (Login, fehlgeschlagene Zugriffe, Rechteänderungen, Zugriff auf sensible Daten) protokolliert?

## Phase 8 – Frontend

- **SF-13** Ist das Frontend gegen XSS, Token-Diebstahl und Open Redirects geschützt, und enthält das Bundle keine Secrets?

## Phase 9 – Stack- und Domänenregeln

Prüfe die geladenen Regeln (SSB, SKT, SRE, STS, GD). Sie verfeinern S-Regeln; melde ein Problem nur einmal, unter der spezifischsten Regel.

- **SF-14** Werden die framework-spezifischen Sicherheitsmechanismen richtig genutzt statt umgangen?
- **SF-15** (nur mit GD) Erfüllt der Umgang mit Gesundheitsdaten Datenminimierung, Zugriffsprotokollierung und Verschlüsselung?

## Phase 10 – Report und Maßnahmenplan

1. Findings bilden, bewerten, sortieren (SKILL.md, Abschnitte 4 und 5).
2. Für jedes Finding einen Fix als Code, für Hoch/Kritisch zusätzlich einen Regressionstest vorschlagen.
3. Maßnahmenplan: **Sofort** (Kritisch, Secrets rotieren), **Vor dem nächsten Release** (Hoch), **Geplant** (Mittel), **Härtung** (Niedrig/Info, Werkzeuge wie Secret-Scanning und Dependency-Scans in der CI).
