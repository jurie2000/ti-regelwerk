# Spring Boot (SB)

## SB-01 Passende Testebene: Slice-Tests statt überall `@SpringBootTest`
Controller → `@WebMvcTest` (bzw. `@WebFluxTest`), Repositories → `@DataJpaTest`/`@DataJdbcTest`, JSON → `@JsonTest`, REST-Clients → `@RestClientTest`. Reine Service-Logik → einfacher Unit-Test ohne Spring.
`@SpringBootTest` nur für echte End-to-End-Integration innerhalb des Service.
Warum: Volle Kontexte machen die Suite langsam und verschleiern, was eigentlich getestet wird.

## SB-02 Kontext-Caching nicht zerstören
Warnsignale: `@DirtiesContext` ohne Notwendigkeit; viele Testklassen mit jeweils anderer Kombination aus `@MockitoBean`/`@MockBean`/`@MockkBean`, `@TestPropertySource` oder Profilen. Jede Variante erzeugt einen neuen Kontext.
Fix: gemeinsame abstrakte Basisklasse oder gemeinsame Testkonfiguration.
Hinweis: Ab Spring Boot 3.4 ist `@MockBean` deprecated, Ersatz `@MockitoBean` (Spring Framework 6.2).

## SB-03 Echte Datenbank mit Testcontainers
Datenbankspezifisches Verhalten (native Queries, JSONB, Locks, Constraints, Flyway/Liquibase-Migrationen) wird gegen dieselbe DB wie in Produktion getestet, nicht gegen H2. Ab Boot 3.1: `@ServiceConnection`.
Ausnahme: reine Spring-Data-Derived-Queries ohne DB-Spezifika.

## SB-04 Controller-Verträge vollständig testen
Pro Endpunkt: Erfolgsstatus und Response-Body (JSON-Felder), Bean-Validation (`@Valid` → 400 mit Fehlerdetails), nicht gefunden (404), Konflikte (409), Mapping von Exceptions durch `@ControllerAdvice`/`ProblemDetail`. Mit `MockMvc` bzw. `MockMvcTester` (ab 6.2) oder `WebTestClient`.

## SB-05 Security pro Endpunkt
Für jeden geschützten Endpunkt: anonym → 401, falsche Rolle → 403, richtige Rolle → 2xx. Zugriff auf fremde Ressourcen (Objekt-Ebene) gesondert. Werkzeuge: `@WithMockUser`, `SecurityMockMvcRequestPostProcessors.jwt()`, `csrf()`.
Schweregrad mindestens Mittel, bei personenbezogenen oder Gesundheitsdaten Hoch.

## SB-06 Konstruktorinjektion
Keine Feldinjektion (`@Autowired` auf Feldern, `lateinit var` mit `@Autowired` in Kotlin). Konstruktorinjektion erlaubt Unit-Tests ohne Spring und macht Abhängigkeiten sichtbar.

## SB-07 Transaktionen ehrlich testen
`@Transactional` auf Testklassen rollt nach jedem Test zurück und verbirgt so `LazyInitializationException`, fehlende Flushes, Commit-Hooks (`@TransactionalEventListener`) und Constraint-Verletzungen beim Commit. Für solche Fälle mindestens einen Test ohne Test-Transaktion, Daten anschließend explizit aufräumen.

## SB-08 Externe HTTP-Aufrufe
Kein echter Netzwerkverkehr in Tests. `MockRestServiceServer` für `RestTemplate`/`RestClient`, WireMock für alles andere. Getestet werden Erfolg, 4xx, 5xx, Timeout und kaputtes JSON sowie Retry/Circuit-Breaker-Verhalten, falls konfiguriert.

## SB-09 Konfiguration und Properties
`@ConfigurationProperties` mit `@Validated` haben einen Test, dass ungültige Werte den Start verhindern (`ApplicationContextRunner`). Eigene Auto-Configurations und `@Conditional`-Beans werden mit `ApplicationContextRunner` getestet.

## SB-10 Asynchrones, Scheduling, Messaging
`@Async`, `@Scheduled`, Kafka/RabbitMQ-Listener: Logik in testbare Methode auslagern und direkt testen; Integration mit Testcontainers (Kafka, RabbitMQ) und Awaitility statt `Thread.sleep`. Fehlerfälle: Dead-Letter, Retry, doppelte Nachricht (Idempotenz).
