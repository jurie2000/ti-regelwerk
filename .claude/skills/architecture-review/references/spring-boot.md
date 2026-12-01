# Spring Boot (ASB)

## ASB-01 Persistenz- und Web-Modelle getrennt halten
JPA-Entities werden nicht als Request- oder Response-Modell verwendet (Kopplung von Datenbankschema und API). Verlangt das Soll einen frameworkfreien Kern, enthalten Domänenklassen keine Spring- oder JPA-Annotationen; dann eigene Persistenzmodelle mit Mapping im Adapter.

## ASB-02 Dünne Controller
Controller übersetzen HTTP in Aufrufe der Anwendungsschicht und zurück. Keine Fachlogik, keine Repository-Zugriffe, keine Transaktionssteuerung.

## ASB-03 Transaktionsgrenzen in der Anwendungsschicht
`@Transactional` an Use-Case- bzw. Service-Methoden, nicht an Controllern und nicht verstreut auf vielen kleinen Repository-Aufrufen, die zusammen eine fachliche Einheit bilden.

## ASB-04 Modularer Monolith mit Spring Modulith
Ist Spring Modulith im Einsatz oder ein modularer Monolith das Soll: Module als direkte Unterpakete des Hauptpakets, Interna in Unterpaketen, Verifikation per `ApplicationModules.of(App::class.java).verify()` als Test, modulübergreifende Kommunikation bevorzugt über Application Events.

## ASB-05 Konfiguration pro Modul gebündelt
`@ConfigurationProperties` pro Modul statt verstreuter `@Value`-Injektionen; Konfigurationsklassen liegen im Modul, das sie nutzt.

## ASB-06 Keine zirkulären Bean-Abhängigkeiten
`spring.main.allow-circular-references=true` oder `@Lazy` als Workaround gegen Zyklen sind Findings unter AR-02, weil sie einen strukturellen Zyklus verdecken.

## ASB-07 Events gezielt einsetzen
Application Events entkoppeln Module, wenn der Auslöser das Ergebnis nicht braucht. `@TransactionalEventListener`, wenn erst nach Commit reagiert werden soll. Kein Ersatz für synchrone Abfragen, deren Ergebnis benötigt wird.

## ASB-08 Gradle-Multi-Modul sauber geschnitten
`implementation` statt `api`, wo Abhängigkeiten nicht Teil der öffentlichen Schnittstelle sind. Das Boot-Anwendungsmodul enthält nur Verdrahtung und Konfiguration, keine Fachlogik.
