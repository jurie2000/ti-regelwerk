# Allgemeine Performance-Regeln (P)

## P-01 Keine Abfragen in Schleifen (N+1)
Datenbank- oder HTTP-Aufrufe pro Element einer Liste, direkt oder versteckt über Lazy Loading und Getter in Mappern.
- **Fix:** gemeinsam laden (Join, `IN`-Abfrage, Batch-Endpunkt), dann im Speicher zuordnen.

## P-02 Unbegrenzte Datenmengen vermeiden
Jede Liste, die mit den Daten wächst, ist begrenzt: Pagination (bei großen Tabellen Keyset/Seek statt Offset), Limit, Streaming für Exporte.
- **Signale:** `findAll()` auf Fachtabellen, Endpunkte ohne Seitenparameter, Export baut komplette Liste im Speicher.

## P-03 Indizes für Filter, Joins und Sortierung
Spalten in `WHERE`, `JOIN` und `ORDER BY` neuer oder geänderter Abfragen sind indiziert; neue Indizes stehen in der Migration.
- **Nicht prüfbar:** Schema nicht im Repo → ❔.

## P-04 Nur benötigte Daten laden
Kein Laden ganzer Objektgraphen für eine Anzeige weniger Felder, kein `SELECT *` über breite Tabellen, Zählen per `COUNT` statt Laden aller Datensätze, Existenzprüfung per `EXISTS`.

## P-05 Passende Datenstrukturen und Komplexität
Suchen in Listen innerhalb von Schleifen (`list.contains`, `find`) über Fachdaten → `Set`/`Map`. Wiederholtes Sortieren oder Filtern derselben Daten vermeiden.
- **Ausnahme:** nachweislich kleine, feste Mengen.

## P-06 Kein Blockieren an der falschen Stelle
Lange oder blockierende Operationen laufen nicht auf Event-Loop, UI-Thread oder CPU-Dispatcher. Unabhängige Aufrufe können parallel laufen (mit Begrenzung).

## P-07 Verbindungen und Clients wiederverwenden
HTTP-Clients, Datenbankverbindungen und teure Objekte (Parser, Mapper, Regex) werden einmal erstellt und wiederverwendet; Pools sind passend dimensioniert. Keine externen Aufrufe innerhalb offener Datenbanktransaktionen, weil sie Verbindungen blockieren.

## P-08 Caching begrenzt und invalidierbar
Teure, häufig gelesene, selten geänderte Daten werden gecacht. Jeder Cache hat Größenbegrenzung, Ablaufzeit und eine klare Invalidierung. Keine wachsenden `Map`s als selbstgebauter Cache.

## P-09 Speicher und Ressourcen freigeben
Streams, Dateien und Verbindungen werden geschlossen (`use`, `try-with-resources`, `finally`). Keine statischen oder modulweiten Sammlungen, die unbegrenzt wachsen. Große Dateien werden gestreamt statt komplett geladen.

## P-10 Batch-Verarbeitung in Blöcken
Massenoperationen in Blöcken (Chunking) mit Batch-Inserts/-Updates und begrenzter Transaktionsgröße statt einzelner Statements oder einer Riesentransaktion.

## P-11 Schlanke Payloads
Antworten enthalten nur benötigte Felder; große Antworten sind paginiert und komprimiert (gzip/br am Server oder Proxy). Keine großen Binärdaten als Base64 in JSON, wo ein Download-Endpunkt passt.

## P-12 Performance messbar abgesichert
Kritische Pfade haben Messpunkte (Metriken, Query-Zähler in Tests, Benchmarks, Performance-Budgets).
- **Schweregrad:** fehlend = Niedrig.
