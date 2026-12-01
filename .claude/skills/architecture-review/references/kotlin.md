# Kotlin (AKT)

## AKT-01 `internal` als Modulgrenze
In Gradle-Modulen schützt `internal` Implementierungsdetails vor anderen Modulen. Bibliotheks- und Kernmodule mit `explicitApi()`, damit nichts versehentlich öffentlich wird.

## AKT-02 Fachliche Ergebnistypen im Kernmodul
`sealed`-Hierarchien für Ergebnisse und Fehler des Fachkerns liegen im Kernmodul (sie müssen im selben Modul und Paket definiert sein). Adapter übersetzen sie in HTTP-Status oder Nachrichten, nicht umgekehrt.

## AKT-03 Paket- und Verzeichnisstruktur stimmen überein
Paketdeklaration und Verzeichnis passen zusammen; Top-Level-Funktionen liegen in Dateien des Pakets, zu dem sie fachlich gehören.

## AKT-04 Architekturregeln mit Konsist oder ArchUnit
Kotlin-Projekte sichern Regeln mit Konsist (Kotlin-nativ) oder ArchUnit ab. Beispiel Konsist:
```kotlin
@Test
fun `domain hängt nicht von adapter ab`() {
    Konsist.scopeFromProject()
        .assertArchitecture {
            val domain = Layer("Domain", "..domain..")
            val adapter = Layer("Adapter", "..adapter..")
            domain.dependsOnNothing()
            adapter.dependsOn(domain)
        }
}
```

## AKT-05 Mapper an der Grenze
Extension-Mapper (`fun PatientEntity.toDomain()`, `fun Patient.toResponse()`) liegen im Adapter, der beide Typen kennt. Eine Extension im Domänenpaket, die DTOs oder Entities importiert, verletzt AR-01.
