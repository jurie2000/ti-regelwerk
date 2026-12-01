# Gelber Grad

## Y-01 · ISP (Interface Segregation Principle)
- **Signale:** große Interfaces, von denen Clients oder Implementierer nur Teile nutzen; leere Methoden oder `NotImplemented`-Fehler in Implementierungen; geringe Kohäsion der Interface-Methoden.
- **Fix:** Extract Interface, kleine kohäsive Schnittstellen.
- **Ausnahme:** von externem Standard vorgegebene Schnittstellen.
- **Nicht anwendbar:** keine Interfaces, Protokolle oder abstrakten Klassen im Prüfumfang.

## Y-02 · DIP (Dependency Inversion Principle)
- **Signale:** `new KonkreteKlasse()` für Dienste (Datenbank, Mail, Dateien, Netzwerk) in Fachklassen; statische Zugriffe auf Infrastruktur, Singletons, globaler Zustand; Abhängigkeiten nicht über den Konstruktor hineingereicht.
- **Fix:** Interface einführen, Abhängigkeit per Konstruktor injizieren.
- **Ausnahme:** Wertobjekte, Standardbibliothekstypen ohne Seiteneffekte.

## Y-03 · LSP (Liskov Substitution Principle)
- **Prüfen:** Verhalten vergleichen („verhält sich wie“), nicht nur Struktur.
- **Signale:** Unterklasse wirft Exceptions, wo die Basisklasse keine wirft; schränkt Wertebereich ein oder liefert schwächere Ergebnisse; Typabfragen im Client (`instanceof`, Typ-Switches); geerbtes Verhalten abgeschaltet.
- **Fix:** Hierarchie überarbeiten, Komposition (R-04).
- **Ausnahme:** keine.
- **Nicht anwendbar:** keine Vererbung im Prüfumfang.

## Y-04 · Principle of Least Astonishment
- **Signale:** Abfragemethoden (`getX`, `isX`, `find…`) mit Seiteneffekten (Verstoß gegen Command Query Separation); Name verspricht etwas anderes als die Methode tut; unerwartete Veränderung von Parametern.
- **Fix:** umbenennen oder in Befehl und Abfrage trennen.
- **Ausnahme:** dokumentierte Sprach- oder Framework-Idiome (z. B. Lazy Loading in Gettern).

## Y-05 · Information Hiding
- **Signale:** öffentliche Felder, die die Implementierung preisgeben; interne Collections werden direkt zurückgegeben und außen verändert; `public`, wo `private` genügt; Implementierungsdetails im Namen (`getFromMysqlTable`).
- **Fix:** Sichtbarkeit reduzieren, defensive Kopien oder unveränderliche Sichten zurückgeben.
- **Ausnahme:** reine Datenklassen (DTOs, Konfigurationsobjekte).
- **Nicht anwendbar:** keine Klassen im Prüfumfang.
