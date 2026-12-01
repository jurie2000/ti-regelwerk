# TypeScript (PTS)

## PTS-01 Lookups statt Suchen in Schleifen
`array.find`/`includes`/`filter` innerhalb von Schleifen über große Arrays → vorher `Map`/`Set` aufbauen. Mehrfach wiederholte Ketten über dieselben Daten einmal berechnen.

## PTS-02 Unabhängige `await`s parallelisieren
`await` in Schleifen für voneinander unabhängige Operationen → `Promise.all` bzw. `Promise.allSettled`, bei vielen Elementen mit Begrenzung der Parallelität (z. B. `p-limit`).

## PTS-03 Event-Loop im Node-Backend nicht blockieren
Keine synchronen APIs (`readFileSync`, `pbkdf2Sync`, große `JSON.parse` in einem Stück) im Request-Pfad; CPU-intensive Arbeit in Worker Threads oder eigene Dienste.

## PTS-04 Große Objekte nicht unnötig kopieren
`JSON.parse(JSON.stringify(x))` oder `structuredClone` auf großen Objekten in Hot Paths, wiederholtes Spread großer Arrays in Schleifen (`acc = [...acc, x]`) vermeiden.

## PTS-05 Listener, Intervalle und Abos aufräumen
`addEventListener`, `setInterval`, WebSocket- und Store-Abos werden wieder entfernt (Cleanup in `useEffect`, `AbortController`, `dispose`). Modulweite Maps wachsen nicht unbegrenzt.

## PTS-06 Tree-Shaking nicht verhindern
Barrel-Dateien und Module mit Seiteneffekten können verhindern, dass ungenutzter Code entfernt wird. Bibliothekspakete deklarieren `"sideEffects": false`, wo zutreffend; große Barrels im Frontend gezielt umgehen.
