# TypeScript (STS)

## STS-01 Typen sind keine Validierung
Typen existieren zur Laufzeit nicht. Daten von außen (API-Antworten, Formulare, URL-Parameter, `postMessage`, Storage, Webhooks, Request-Bodies in Node) werden mit einem Schema validiert (Zod, Valibot, io-ts) bevor sie genutzt werden. Verstoß: `const user = (await res.json()) as User` und anschließende Sicherheitsentscheidung auf Basis von `user.role`.

## STS-02 Prototype Pollution
Tiefes Zusammenführen oder Setzen von Pfaden mit Eingaben (`merge`, `set(obj, path, value)`, `Object.assign` mit verschachtelten Eingaben, eigene `deepMerge`) muss Schlüssel wie `__proto__`, `constructor`, `prototype` ablehnen. Für Lookup-Tabellen mit Eingabeschlüsseln `Map` oder `Object.create(null)` verwenden. Veraltete Versionen von lodash, minimist u. Ä. prüfen (S-09).

## STS-03 `any` und Casts an sicherheitsrelevanten Stellen
`any`, `as`, Non-Null-Assertion `!` und `@ts-ignore` an Stellen mit Authentifizierung, Autorisierung oder Eingabeverarbeitung schalten genau die Prüfungen ab, die Fehler sichtbar machen würden. `noImplicitAny` und `strict` aktiv.

## STS-04 Schwache Vergleiche in Prüfungen
Berechtigungs- und Token-Prüfungen mit `===` und expliziten Werten, nicht mit Truthy-Checks (`if (user.isAdmin)`, wenn der Wert ein String `"false"` sein kann) oder `==`. Geheimnisse (HMAC, Tokens) im Node-Backend mit `crypto.timingSafeEqual` vergleichen.

## STS-05 Reguläre Ausdrücke auf Eingaben
Muster mit verschachtelten Quantoren (`(a+)+`, `(.*)*`) auf Eingaben können ReDoS auslösen (S-12). Eingabelänge begrenzen, Muster vereinfachen oder eine Engine ohne Backtracking nutzen. `new RegExp(userInput)` nur mit Escaping.

## STS-06 Node-Backend (falls vorhanden)
`child_process.exec`/`execSync` mit Eingaben vermeiden; `execFile`/`spawn` mit Argument-Array ohne `shell: true`. Dateipfade aus Eingaben mit `path.resolve` gegen ein Basisverzeichnis prüfen. Express/Fastify: `helmet`, Body-Size-Limits, Rate-Limiting am Login, `trust proxy` korrekt. Kein `eval`/`vm` mit Eingaben.

## STS-07 Abhängigkeiten und Build-Kette
Lockfile eingecheckt, Installation in CI mit `npm ci`/`pnpm install --frozen-lockfile`. `npm audit --omit=dev` ohne offene Hoch/Kritisch-Treffer auf genutzten Pfaden. Neue Pakete mit `postinstall`-Skripten, wenigen Downloads oder ähnlich klingenden Namen hinterfragen. Optional `ignore-scripts=true` in `.npmrc`.

## STS-08 Sichere Defaults in eigenen APIs
Eigene Hilfsfunktionen für HTTP, HTML oder Pfade sollen sicher per Default sein: Encoding an, Credentials nur gezielt (`credentials: 'include'` nicht global), Timeouts gesetzt, Fehler nicht stillschweigend als Erfolg behandeln (`catch {}` in Auth-Code ist ein Fail-open-Warnsignal).
