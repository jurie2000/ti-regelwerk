# React (SRE)

## SRE-01 `dangerouslySetInnerHTML` nur bereinigt
JSX encodiert Text automatisch. `dangerouslySetInnerHTML` umgeht das und ist nur mit vorheriger Bereinigung durch DOMPurify (oder gleichwertig) zulässig. Gilt auch für Markdown-Renderer mit aktiviertem Roh-HTML (`rehype-raw` ohne `rehype-sanitize`).

## SRE-02 URLs aus Daten in `href`, `src`, `window.location`
Nutzerdaten in Links ermöglichen `javascript:`-URLs. Protokoll per Allowlist prüfen (`http:`, `https:`, `mailto:`), z. B. über `new URL(value)` und `url.protocol`. Gilt auch für `iframe src` und `window.open`.

## SRE-03 Tokens nicht in Web Storage
Access- und Refresh-Tokens nicht in `localStorage`/`sessionStorage`, weil jedes XSS sie auslesen kann. Bevorzugt: `HttpOnly`-, `Secure`-, `SameSite`-Cookies über ein Backend-for-Frontend, oder Access-Token nur im Speicher mit kurzer Laufzeit.

## SRE-04 Keine Secrets im Bundle
Alle Umgebungsvariablen mit `VITE_`, `REACT_APP_` oder `NEXT_PUBLIC_` sind öffentlich im ausgelieferten JavaScript. Dort nur öffentliche Werte (API-Basis-URL, öffentliche Client-ID). API-Keys mit Berechtigungen gehören ins Backend.

## SRE-05 UI-Ausblendung ist keine Zugriffskontrolle
Versteckte Buttons, geschützte Routen (`<ProtectedRoute>`) und Rollenflags im Client verbessern die Bedienung, schützen aber nichts. Für jede im UI eingeschränkte Aktion muss das Backend selbst prüfen (S-01); fehlt das, ist es ein Finding unter S-01.

## SRE-06 Gefährliche DOM-APIs
Kein `eval`, `new Function`, `setTimeout("string")`, `ref.current.innerHTML = …`, `document.write` mit Daten. Drittanbieter-Skripte nur mit Subresource Integrity (`integrity`) bzw. aus eigener Auslieferung.

## SRE-07 Open Redirect
Weiterleitungsziele aus URL-Parametern (`?returnUrl=`, `?next=`) nur als relative Pfade derselben Anwendung oder gegen eine Allowlist erlauben. Verstoß: `navigate(params.get('next'))`, `window.location.href = returnUrl`.

## SRE-08 Sensible Daten im Client
Keine sensiblen Daten in URL-Pfaden oder Query-Parametern (landen in Verlauf, Logs, Referer), in Analytics-Events, Fehler-Trackern (Sentry: `beforeSend` filtern) oder dauerhaftem Storage. Source Maps nicht öffentlich ausliefern, wenn sie interne Details offenlegen. Persistierter Store (`redux-persist`, React-Query-Persist) ohne sensible Inhalte.

## SRE-09 `postMessage` und Einbettung
Bei `window.addEventListener('message', …)` immer `event.origin` gegen erwartete Origins prüfen; beim Senden konkretes `targetOrigin` statt `'*'`. Eigene Anwendung gegen Clickjacking schützen (`frame-ancestors` per CSP, serverseitig).

## SRE-10 CSP-Tauglichkeit
Code soll mit einer strikten Content-Security-Policy laufen: keine Inline-Event-Handler im HTML, keine Inline-Skripte ohne Nonce, kein `unsafe-eval`. Fehlende CSP in der Auslieferung ist unter S-08 zu melden, sofern die Auslieferungskonfiguration im Repo liegt; sonst ❔.
