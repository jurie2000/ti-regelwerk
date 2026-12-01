# Grüner Grad

## G-01 · OCP (Open Closed Principle)
- **Signale:** `switch`/`if-else`-Ketten über Typ, Art oder Kategorie, die für jede neue Variante erweitert werden müssen; dieselbe Typunterscheidung an ≥ 2 Stellen; Flags, die Verhalten umschalten.
- **Fix:** Replace Conditional with Strategy oder Polymorphismus.
- **Ausnahme:** stabile, abgeschlossene Wertemengen (z. B. Wochentage); nur eine reale Variante (siehe B-01).

## G-02 · Tell, don't ask
- **Signale:** Aufrufer holt Zustand per Getter, entscheidet außerhalb und setzt Zustand zurück; anämische Klassen mit Logik in Service-Klassen; Muster `if (obj.isX()) obj.doY()`.
- **Fix:** Verhalten ins Objekt verlagern.
- **Ausnahme:** reine Datenklassen (DTOs, Konfigurationsobjekte).
- **Nicht anwendbar:** keine Klassen im Prüfumfang.

## G-03 · Law of Demeter
- **Erlaubte Aufrufziele:** eigene Klasse, Parameter, assoziierte Objekte, selbst erzeugte Objekte.
- **Signale:** Aufrufketten mit ≥ 2 Navigationsschritten über fremde Fachtypen (`a.getB().getC().doX()`).
- **Fix:** Delegationsmethode einführen oder Verantwortung verlagern.
- **Ausnahme:** reine Datenklassen und Konfigurationshierarchien (`config.Pages.Margins.Left`), Builder, Fluent-Interfaces, Collection-Pipelines.
