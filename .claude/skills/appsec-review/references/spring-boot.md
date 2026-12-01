# Spring Boot (SSB)

## SSB-01 SecurityFilterChain mit Default Deny
Die letzte Regel ist `anyRequest().authenticated()` oder `denyAll()`. `permitAll()` nur für explizit benannte Pfade. Matcher-Reihenfolge prüfen: eine breite Regel vor einer spezifischen hebelt diese aus. Verstoß: `requestMatchers("/**").permitAll()`, `web.ignoring()` für API-Pfade.

## SSB-02 Methoden- und Objektsicherheit
`@EnableMethodSecurity` aktiv, wenn `@PreAuthorize` verwendet wird (sonst wirkungslos). Objektprüfung über `@PreAuthorize("@access.canRead(#id, authentication)")`, `@PostAuthorize` oder Owner-Filter im Repository (`findByIdAndOwnerId`). Achtung: Aufrufe innerhalb derselben Klasse umgehen Proxy-basierte Annotationen.

## SSB-03 CSRF passend zum Authentifizierungsmodell
Deaktivieren (`csrf { disable() }`) nur bei rein tokenbasierten, zustandslosen APIs ohne Cookies. Bei Session- oder Cookie-Authentifizierung bleibt CSRF aktiv (für SPAs z. B. `CookieCsrfTokenRepository`).

## SSB-04 Actuator und Management
Nur `health` und `info` öffentlich, `show-details` nicht `always` für Anonyme. `env`, `configprops`, `heapdump`, `threaddump`, `loggers`, `mappings` nicht öffentlich; besser eigener Management-Port im internen Netz. Verstoß: `management.endpoints.web.exposure.include=*` ohne Schutz.

## SSB-05 Datenzugriff ohne Injection
`@Query` mit benannten Parametern (`:id`), nie String-Verkettung, auch nicht bei `nativeQuery = true`. `JdbcTemplate`/`NamedParameterJdbcTemplate` mit Parametern. Dynamische Sortierung (`ORDER BY`) nur über Allowlist bzw. `Sort` mit geprüften Feldnamen. Keine Eingaben in SpEL-Ausdrücken auswerten.

## SSB-06 DTOs statt Entities, sichere Jackson-Konfiguration
Request-Bodies binden auf DTOs; JPA-Entities als `@RequestBody` ermöglichen Mass Assignment (S-14). Responses nur über DTOs, damit keine internen Felder durchsickern. Jackson Default Typing (`activateDefaultTyping`, `@JsonTypeInfo(use = CLASS)`) nicht für Eingaben aus dem Netz.

## SSB-07 Fehlerbehandlung
`server.error.include-stacktrace=never`, `include-message`/`include-binding-errors` nicht `always` in Produktion. `@ControllerAdvice`/`ProblemDetail` geben keine Exception-Texte mit internen Details zurück.

## SSB-08 CORS
Konkrete Origins statt `*`; niemals `allowedOriginPatterns("*")` zusammen mit `allowCredentials(true)`. CORS zentral in der Security-Konfiguration, nicht verstreut per `@CrossOrigin("*")`.

## SSB-09 OAuth2/OIDC Resource Server
`issuer-uri` bzw. `jwk-set-uri` gesetzt, Audience-Prüfung ergänzt (Spring prüft `aud` nicht automatisch), Scopes/Rollen-Mapping explizit (`JwtAuthenticationConverter`). Keine eigene JWT-Parsing-Logik neben Spring Security. Clock-Skew klein halten.

## SSB-10 Konfiguration und Secrets
Keine Klartext-Secrets in `application*.yml/properties`; Platzhalter `${DB_PASSWORD}` mit Bezug aus Umgebung, Vault oder Secret-Manager. `spring.jpa.show-sql` und Logging von SQL-Parametern (`org.hibernate.orm.jdbc.bind=TRACE`) nicht in Produktion, weil Daten in Logs landen. Dev-Profile dürfen nicht versehentlich in Produktion aktiv sein.

## SSB-11 Security-Header und HTTPS
Spring-Security-Standardheader nicht pauschal deaktivieren (`headers { disable() }`). CSP ergänzen, wenn das Backend HTML ausliefert. HSTS aktiv hinter TLS. Hinter einem Proxy `server.forward-headers-strategy` korrekt setzen, damit Redirects und Secure-Cookies stimmen. Session-Cookies mit `Secure`, `HttpOnly`, `SameSite`.
