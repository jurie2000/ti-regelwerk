# Spring Boot / JPA (PSB)

## PSB-01 Fetching bewusst steuern
`@ManyToOne` und `@OneToOne` sind in JPA standardmäßig `EAGER`; auf `LAZY` setzen und benötigte Beziehungen gezielt per `JOIN FETCH` oder `@EntityGraph` laden. `spring.jpa.open-in-view=false`, damit Lazy Loading nicht unbemerkt in der Web-Schicht nachlädt. Bei mehreren Collections per Fetch Join auf kartesisches Produkt achten (getrennte Abfragen oder `@BatchSize`).

## PSB-02 Lesezugriffe mit Projektionen
Für Listen und Anzeigen DTO- oder Interface-Projektionen statt vollständiger Entities. Lesende Service-Methoden mit `@Transactional(readOnly = true)`.

## PSB-03 Pagination richtig
`Pageable` für begrenzte Listen; bei sehr großen Tabellen `Slice` oder Keyset-Pagination, weil `Page` zusätzlich eine teure `COUNT`-Abfrage ausführt. `Pageable` mit Obergrenze für die Seitengröße.

## PSB-04 Batch-Schreiben
`hibernate.jdbc.batch_size` gesetzt, `order_inserts`/`order_updates` aktiv. ID-Generierung `IDENTITY` verhindert Insert-Batching; für Massen-Inserts `SEQUENCE` mit passender `allocationSize`. Große Mengen in Blöcken mit `flush()`/`clear()` oder per `JdbcTemplate.batchUpdate`.

## PSB-05 Verbindungspool und Transaktionsdauer
HikariCP-Poolgröße zur Last und Datenbank passend. Keine HTTP-Aufrufe oder langen Berechnungen innerhalb von `@Transactional`-Methoden, weil die Verbindung so lange belegt bleibt.

## PSB-06 Spring Cache begrenzt
`@Cacheable` mit konfiguriertem, begrenztem Cache-Provider (z. B. Caffeine mit `maximumSize` und `expireAfterWrite`) statt des unbegrenzten Default-`ConcurrentMapCache`. Selbstaufrufe innerhalb derselben Klasse umgehen den Cache-Proxy.

## PSB-07 Threads und Executor
Für blockierendes I/O ab Spring Boot 3.2 mit Java 21 virtuelle Threads (`spring.threads.virtual.enabled=true`) erwägen. `@Async` mit eigenem, begrenztem Executor (Pool- und Queue-Größe) statt ungeprüfter Defaults. In WebFlux keine blockierenden Aufrufe auf Event-Loop-Threads.
