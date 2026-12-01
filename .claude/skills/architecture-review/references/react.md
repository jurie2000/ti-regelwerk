# React (ARE)

## ARE-01 Feature-basierte Struktur
Code nach Fachbereich gruppieren (`features/patient/{components,hooks,api}`), nicht global nach Art (`components/`, `hooks/`, `utils/` mit allem). Gemeinsam genutzte UI in `shared/ui`.

## ARE-02 Präsentation und Datenzugriff trennen
Seiten oder Container laden Daten und reichen sie weiter; tief verschachtelte UI-Komponenten rufen keine APIs auf. Wiederverwendbare Komponenten kennen weder Routing noch Server.

## ARE-03 Server-State und Client-State getrennt
Server-Daten über eine Datenschicht wie TanStack Query oder SWR; globaler Store (Redux, Zustand) nur für echten Client-Zustand. Server-Daten nicht zusätzlich im Store duplizieren.

## ARE-04 Feature-Grenzen respektieren
Features importieren voneinander nur über eine öffentliche Datei (`features/patient/index.ts`), nicht aus Interna. Direkte Abhängigkeiten zwischen Features möglichst vermeiden; Gemeinsames nach `shared/`.

## ARE-05 Zentrale API-Schicht
HTTP-Aufrufe laufen über einen zentralen Client bzw. aus OpenAPI generierte Funktionen, nicht über verstreute `fetch`-Aufrufe in Komponenten.

## ARE-06 Routing spiegelt Features
Routen sind nach Features organisiert und werden pro Feature geladen; Seitenkomponenten sind dünne Einstiege in ein Feature.

## ARE-07 Design-System ohne Fachlogik
`shared/ui` bzw. das Design-System enthält keine Fachbegriffe und keinen Datenzugriff.
