# React (RE)

## RE-01 Testen wie Nutzende: React Testing Library
Komponenten werden über das gerenderte Ergebnis getestet, nicht über State, Props-Interna oder Instanzmethoden. Query-Priorität: `getByRole` (mit `name`) → `getByLabelText` → `getByText` → `getByTestId` nur als letzte Wahl. Verstoß: Enzyme, `container.querySelector`, Tests auf Klassennamen.

## RE-02 `userEvent` statt `fireEvent`
Interaktionen mit `@testing-library/user-event` (`const user = userEvent.setup(); await user.click(...)`), weil es echte Ereignisfolgen (Fokus, Tastatur, Pointer) abbildet.

## RE-03 Asynchrones korrekt abwarten
`findBy*` und `waitFor` statt fester Timeouts. Keine `act()`-Warnungen im Testlauf ignorieren; sie zeigen nicht abgewartete Updates. In `waitFor` nur Assertions, keine Seiteneffekte.

## RE-04 Netzwerk mit MSW mocken
API-Aufrufe über Mock Service Worker auf Netzwerkebene abfangen, statt `fetch`/`axios`/Query-Hooks pro Test zu mocken. So bleiben Datenschicht und Komponente gemeinsam getestet. Fehlerantworten (4xx, 5xx, Netzwerkfehler) mit `server.use(...)` im jeweiligen Test.

## RE-05 Alle Zustände datenladender Komponenten
Für jede Komponente mit Datenabruf: Laden, Erfolg, Leer, Fehler. Bei Mutationen zusätzlich: Pending/deaktivierter Button, Erfolgsmeldung, Fehlermeldung, kein Doppel-Submit.

## RE-06 Custom Hooks und Logik
Fachlogik aus Komponenten in Hooks oder reine Funktionen auslagern und dort direkt testen. Hooks mit `renderHook` aus `@testing-library/react`.

## RE-07 Barrierefreiheit
Rollenbasierte Queries (RE-01) sichern Semantik bereits mit ab. Zusätzlich für zentrale Seiten/Formulare: automatischer Check mit `jest-axe`/`vitest-axe` oder `@axe-core/playwright`. Tastaturbedienung bei Dialogen, Menüs und Formularen testen.

## RE-08 Snapshot-Tests sparsam
Große Komponenten-Snapshots prüfen nichts Fachliches und werden blind aktualisiert. Erlaubt: kleine, stabile Ausgaben (Formatierungs-Utils, Inline-Snapshots). Große Snapshots als Ersatz für Verhaltenstests = Verstoß gegen A-07.

## RE-09 Formulare
Validierung (Pflichtfeld, Format, Grenzwerte), Fehlermeldungen am richtigen Feld, Submit mit korrekten Daten, Server-Validierungsfehler, Zurücksetzen. Bei React Hook Form/Formik das Verhalten testen, nicht die Bibliothek.

## RE-10 E2E für kritische Nutzerabläufe
Playwright (oder Cypress) für die 3–5 wichtigsten Abläufe (Login, Kernprozess, Bezahlen/Absenden). Stabile Locator (`getByRole`), keine festen Waits, eigene Testdaten pro Lauf. Logikdetails gehören in Komponenten-Tests, nicht in E2E (A-02).

## RE-11 Provider über eigenen Render-Wrapper
Router, QueryClient, Theme, i18n, Store über eine gemeinsame `renderWithProviders`-Hilfsfunktion. Pro Test einen frischen `QueryClient` mit `retry: false`, damit Fehlerzustände sofort sichtbar sind und kein Cache zwischen Tests leckt.
