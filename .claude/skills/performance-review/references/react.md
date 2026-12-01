# React (PRE)

## PRE-01 Unnötige Re-Renders vermeiden
Signale: neue Objekte oder Funktionen als Props an memoisierte Kinder, Context-Werte, die bei jedem Render neu erzeugt werden, Zustand zu weit oben im Baum, großer Context für häufig wechselnde Werte. Fix: Zustand nach unten verlagern, Context aufteilen, `useMemo`/`useCallback`/`memo` gezielt. Wird der React Compiler eingesetzt, sind manuelle Memoisierungen meist überflüssig.
- **Belegen:** nur melden, wenn die Komponente teuer ist oder häufig rendert; Messvorschlag React Profiler.

## PRE-02 Teure Berechnungen im Render
Sortieren, Filtern oder Gruppieren großer Datenmengen bei jedem Render → `useMemo` oder Berechnung in der Datenschicht (Selektor, `select` in TanStack Query).

## PRE-03 Lange Listen virtualisieren
Listen und Tabellen mit vielen hundert Zeilen mit Virtualisierung (z. B. TanStack Virtual, react-window) oder Pagination. Stabile `key`s aus IDs, nicht aus dem Index, wenn sich die Reihenfolge ändern kann.

## PRE-04 Bundle-Größe und Code-Splitting
Routen und selten genutzte schwere Komponenten (Editoren, Charts, PDF) per `lazy`/dynamischem Import laden. Schwere oder nicht tree-shakebare Bibliotheken (vollständiges `lodash`, `moment`) durch leichtere ersetzen bzw. gezielt importieren.

## PRE-05 Keine Request-Wasserfälle
Daten, die unabhängig voneinander sind, werden nicht nacheinander in verschachtelten Komponenten geladen. Parallel laden, auf Routenebene vorladen (Loader, Prefetch), doppelte Requests über die Datenschicht deduplizieren.

## PRE-06 Effekte ohne Render-Schleifen
Kein abgeleiteter Zustand per `useEffect` + `setState` (direkt berechnen); Effekte mit stabilen Abhängigkeiten, die keine Endlosschleifen oder Mehrfach-Requests auslösen.

## PRE-07 Bilder und Assets
Bilder in passender Größe und modernem Format, `loading="lazy"` unterhalb des sichtbaren Bereichs, feste Abmessungen gegen Layout-Verschiebungen.

## PRE-08 Core Web Vitals messbar
LCP, INP und CLS werden gemessen (Lighthouse-CI, `web-vitals`); Budgets für Bundle-Größe sind definiert.
- **Schweregrad:** fehlend = Niedrig.
