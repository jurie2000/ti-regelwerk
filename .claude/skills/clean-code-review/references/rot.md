# Roter Grad

## R-01 · DRY (Don't Repeat Yourself)
- **Signale:** logikgleiche (nicht nur zeichengleiche) Blöcke ab 5 Zeilen an ≥ 2 Stellen; parallel gepflegte `if`/`switch`-Ketten über denselben Fall; dasselbe Literal (außer `0`, `1`, `-1`, `""`, `true`, `false`) oder dieselbe Validierung/Fehlerbehandlung an ≥ 3 Stellen.
- **Fix:** Extract Method, Konstante einführen; bei Typvarianten Strategy oder Template Method.
- **Ausnahme:** bewusste Duplikation zwischen Modulen zur Entkopplung; zufällige Ähnlichkeit ohne gemeinsamen Änderungsgrund.

## R-02 · KISS (Keep it simple, stupid)
- **Signale:** komplizierte Lösung, wo eine einfache reicht; zu mächtiger Typ (z. B. `List` verlangt, wo Durchlaufen genügt); schwer zu entschlüsselnde Einzeiler und Tricks; eigene Lösungen für Aufgaben der Standardbibliothek; Verschachtelungstiefe > 3; > 4 Parameter.
- **Fix:** vereinfachen, Standardbibliothek nutzen, Guard Clauses, kleinsten ausreichenden Typ verwenden, Parameterobjekt einführen.
- **Ausnahme:** Komplexität, die das Problem selbst erzwingt und im Code begründet ist.

## R-03 · Premature Optimization vermeiden
- **Signale:** Low-Level-Tricks (Bit-Manipulation, unsafe-Code, manuelles Caching, Mikro-Optimierung) ohne erkennbaren Anlass; Hinweis „aus Performance-Gründen“ ohne Messwert; Parallelisierung oder Caching ohne belegten Engpass.
- **Fix:** auf die lesbare Variante zurückbauen; bei echtem Problem zuerst Algorithmus prüfen, dann mit Profiler messen.
- **Ausnahme:** im Code oder PR belegte, gemessene Engpässe.

## R-04 · Komposition vor Vererbung
- **Signale:** Vererbung nur zur Code-Wiederverwendung ohne „verhält-sich-wie“-Beziehung; mehr als 2 eigene Vererbungsebenen (Framework-Basisklassen zählen nicht); Unterklassen schalten Oberklassenverhalten durch Überschreiben ab; Basisklassen als Sammlung von Hilfsmethoden.
- **Fix:** Komposition über eine klar definierte Schnittstelle.
- **Ausnahme:** Framework erzwingt Vererbung; echte Typhierarchie mit einheitlichem Verhaltensvertrag.
- **Nicht anwendbar:** keine Vererbung im Prüfumfang.

## R-05 · IOSP (Integration Operation Segregation Principle)
- **Regel:** Eine Methode ist entweder **Operation** (Logik: Kontrollstrukturen, Berechnungen, I/O- oder Fremd-API-Aufrufe) oder **Integration** (nur Aufrufe von Methoden derselben Codebasis).
- **Signale:** Methode enthält `if`/`for`/`while`/`switch`/`try` oder Berechnungen **und** ruft ≥ 2 eigene Methoden auf; Methode > 20 Zeilen (ohne Leer- und Kommentarzeilen).
- **Fix:** Logikblöcke per Extract Method herauslösen; die Hauptmethode wird reine Integration.
- **Ausnahme:** Methoden mit ≤ 5 Zeilen.
