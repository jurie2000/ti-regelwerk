# Allgemeine Architekturregeln (AR)

## AR-01 Abhängigkeitsrichtung nach innen
Der Fachkern (Domäne, Use Cases) hängt nicht von Framework, Datenbank, HTTP oder Messaging ab; Adapter hängen vom Kern ab.
- **Signale:** Importe von ORM, Web- oder Messaging-Bibliotheken in Domänenpaketen; Fachklassen erben von Framework-Klassen.
- **Ausnahme:** Projekte ohne dokumentiertes Schichten- oder Hexagonal-Soll, in denen JPA-Annotationen an Entities bewusst akzeptiert sind; dann nur Info.

## AR-02 Keine Zyklen
Zwischen Build-Modulen, Top-Level-Paketen und Feature-Ordnern gibt es keine zyklischen Abhängigkeiten.
- **Fix:** gemeinsam genutzten Teil herauslösen, Interface auf die abhängige Seite verschieben (Dependency Inversion) oder Kommunikation über Events.

## AR-03 Schichten nicht überspringen
Aufrufe folgen der Schichtung (z. B. Web → Anwendung → Domäne → Persistenz über Ports).
- **Signale:** Controller nutzt Repository direkt; UI-Komponente ruft Datenbank- oder Low-Level-Client auf.
- **Ausnahme:** dokumentierte, bewusst einfache CRUD-Bereiche ohne Fachlogik.

## AR-04 Fachlicher Schnitt und Kohäsion
Was sich gemeinsam ändert, liegt zusammen. Bevorzugt Struktur nach Fachbereich (Package by Feature), innerhalb dessen nach Schicht.
- **Signale:** eine typische fachliche Änderung verteilt sich auf viele Top-Level-Ordner; Fachbegriffe tauchen verstreut in technischen Paketen auf.

## AR-05 Modulgrenzen mit öffentlicher API
Jedes Modul bzw. Feature hat eine klar abgegrenzte öffentliche Schnittstelle; andere Module nutzen nur diese.
- **Signale:** Importe aus `internal`, `impl`, tiefen Unterordnern oder Persistenzpaketen anderer Module.

## AR-06 Gemeinsamer Code ohne Fachlogik
`common`, `shared`, `core`, `util` enthalten nur fachneutrale Bausteine.
- **Signale:** Fachklassen oder Regeln mehrerer Bereiche im gemeinsamen Modul; fast jedes Modul hängt davon ab und es ändert sich häufig.

## AR-07 Datenhoheit
Jedes Modul bzw. jeder Service besitzt seine Daten. Andere greifen über dessen API zu, nicht über fremde Tabellen, Entities oder Repositories.
- **Signale:** Joins über Tabellen verschiedener Module; Repository eines anderen Moduls injiziert; mehrere Services schreiben in dieselbe Tabelle.

## AR-08 Übersetzung an Grenzen (Anti-Corruption Layer)
Externe Modelle (fremde APIs, generierte Clients, FHIR-Ressourcen, Nachrichtenformate) werden an der Grenze in eigene Modelle übersetzt; Domänenobjekte werden nicht direkt als API-Antwort ausgeliefert.
- **Ausnahme:** reine Durchreich-Dienste ohne eigene Fachlogik.

## AR-09 Querschnittsthemen zentral
Authentifizierung, Transaktionen, Logging, Fehlerabbildung und Konfiguration sind zentral gelöst (Filter, Aspekte, Middleware, Konfigurationsmodul) und nicht in jedem Fachmodul neu umgesetzt.

## AR-10 Externe Systeme hinter Ports
Zugriffe auf externe Systeme (Datenbank, Mail, Konnektor, Drittanbieter-APIs, Dateispeicher) liegen hinter einer fachlich benannten Schnittstelle; der Kern kennt nur diese.
- **Ausnahme:** sehr kleine Anwendungen, in denen eine zusätzliche Schicht nur Aufwand erzeugt (siehe B-01 im Clean-Code-Skill).

## AR-11 Entscheidungen dokumentiert und eingehalten
Bestehende ADRs werden eingehalten. Ein PR, der eine grundlegende Strukturentscheidung trifft (neues Modul, neue Technologie, neuer Kommunikationsweg), ohne ADR → Info.

## AR-12 Architektur ist automatisiert abgesichert
Wichtige Regeln (Abhängigkeitsrichtung, keine Zyklen, Modulgrenzen) sind als Tests oder Lint-Regeln in der CI verankert.
- **Schweregrad:** fehlend = Niedrig.
