# Oranger Grad

## O-01 · SLA (Single Level of Abstraction)
- **Signale:** Aufrufe auf Anwendungsebene neben Low-Level-Details (Bit-Operationen, String-Zerlegung, Index-Arithmetik) in derselben Methode; Framework-Aufrufe und Fachlogik gemischt; öffentliche Methode mit Detailcode statt Delegation.
- **Fix:** Details in benannte Hilfsmethoden auslagern; Klasse von oben (hohe Ebene) nach unten (Details) ordnen.
- **Ausnahme:** Methoden mit ≤ 5 Zeilen.

## O-02 · SRP (Single Responsibility Principle)
- **Signale:** Klasse lässt sich nicht ohne „und“ beschreiben; Methodengruppen bedienen unterschiedliche Felder und Themen; mehrere unabhängige Änderungsgründe; Sammelnamen wie `Manager`, `Helper`, `Util`; Klasse > 300 Zeilen oder > 15 öffentliche Methoden.
- **Fix:** nach Verantwortlichkeiten aufteilen; im Finding die erkannten Verantwortlichkeiten aufzählen.
- **Ausnahme:** reine Fassaden oder Koordinatoren.
- **Nicht anwendbar:** keine Klassen oder Module mit eigenem Zustand im Prüfumfang.

## O-03 · SoC (Separation of Concerns)
- **Signale:** Fachlogik enthält Datenbank-, HTTP- oder Dateizugriffe; Logging, Caching, Transaktionen oder Tracing quer durch Fachmethoden; UI-Code trifft Geschäftsentscheidungen; mehrere Belange in einer Methode ohne Gruppierung.
- **Fix:** Belange in eigene Einheiten auslagern; wo verfügbar Decorators, Middleware oder Aspekte.
- **Ausnahme:** technisch unvermeidbare Vermischung mit klar gruppierten Belangen.

## O-04 · Benennung
- **Regel:** Maßgeblich ist die konsequent eingehaltene Konvention des Projekts, nicht eine bestimmte Form.
- **Signale:** uneinheitliche Schreibweisen ohne Sprachgrund; kryptische oder nichtssagende Namen (`d`, `tmp2`, `proc`, `data1`); Name verrät nicht, was eine Methode tut oder liefert; fehlende Einheit, wo sie relevant ist (`laengeInMM` statt Kommentar „in mm“).
- **Fix:** Rename mit konkretem neuem Namen; Bedeutung oder Einheit in den Namen aufnehmen.
- **Ausnahme:** etablierte Kürzel (`i`, `ctx`, `df`), Namen aus fremden APIs.
