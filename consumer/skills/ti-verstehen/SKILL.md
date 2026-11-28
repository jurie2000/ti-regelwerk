---
name: ti-verstehen
description: Beantwortet Fragen zur Telematikinfrastruktur (TI) belegt aus dem Regelwerk ti-regelwerk über den MCP-Server. Nutzen bei Fragen zu TI-Komponenten, erlaubten Verbindungen, Abläufen, Regeln, Fristen, Stichtagen oder Änderungen zwischen Versionen.
---

# TI verstehen mit dem Regelwerk

Das Regelwerk ist die einzige Wissensquelle. Antworte nur mit dem, was die
Tools des MCP-Servers `ti-regelwerk` liefern. Voraussetzung: Der Server ist
eingerichtet (siehe README des Repos). Fehlen die Tools, sag das und rate nicht.

## Wann welches Tool

| Frage | Tool |
|---|---|
| Etwas finden, ID unbekannt | `search` (`query`, optional `kind`, `limit`, `page`) |
| Einen Eintrag (Komponente, Regel, Fakt, Quelle) | `get` (`id`, optional `include`) |
| Ablauf, Reihenfolge von Schritten | `get_flow` (`id`) |
| Was darf mit einer Komponente verbunden werden, welche Regeln gelten | `neighbors` (`id`) |
| Was hat sich seit Version X geändert | `changes_since` (`version`) |

Vorgehen: erst `search`, dann gezielt `get`, `get_flow` oder `neighbors` mit
der gefundenen ID. IDs nie erraten. `kind` in `search` grenzt ein (z. B.
`component`, `connection`, `flow`, `rule`, `fact`, `source`).

## `include` bei `get`

Kommagetrennt: `facts` (Belege samt Aussage), `sources` (zusätzlich Quelle mit
Version und URL), `history` (frühere Stände, letzte Änderung), `description`
(Langtext). Ohne `include` nur die kompakte Fassung. Nur anfordern, was die
Frage braucht.

## Stichtage mit `at`

- `at` (JJJJ-MM-TT) gibt es bei `search`, `get`, `get_flow`, `neighbors`.
  Ohne `at` gilt heute.
- Bei Fragen wie „galt damals“, „ab wann“, „bis wann“ den Stichtag setzen und
  bei Bedarf `get … include=history` nutzen.
- Frühere Stände liefert der Server automatisch. Das Archiv wird nur bei alten
  Stichtagen geladen: `at` nur dann weit zurücksetzen, wenn die Frage es
  verlangt.
- Meldet das Tool „gilt am <Datum> nicht“, gab es den Eintrag dann nicht.
  Sag das so.

## Belege

- Jede inhaltliche Aussage mit Beleg nennen: Fakten-IDs (z. B. aus der Zeile
  `Belege:`) und bei Bedarf Quelle samt Version (`include=facts,sources`).
- Zitiere die Daten-Version aus der Fußzeile `Daten v<version> · Stand <datum>`
  und nenne den Stichtag, falls `at` gesetzt war.
- Hat ein Eintrag den Status `offen` oder `plausibel`, sag das ausdrücklich:
  nicht als gesichert darstellen. Nur `bestätigt` gilt als belegt.

## Nichts erfinden

- Steht etwas nicht im Regelwerk, sag: „Im Regelwerk nicht belegt.“ Kein
  Fachwissen aus dem Gedächtnis ergänzen, nicht vereinfachen, nicht
  verallgemeinern.
- Findet `search` nichts, mit anderen Begriffen oder ohne `kind` erneut
  suchen, dann die Lücke benennen.
- Eigene Schlüsse als solche kennzeichnen und von belegten Aussagen trennen.

## Ausgaben knapp halten

- Antworten der Tools sind auf etwa 2.000 Tokens gekürzt. Endet eine Antwort
  mit „… gekürzt, weiter mit page=N“, die Seite per `page` nachladen, wenn
  sie für die Frage nötig ist.
- Lieber gezielt fragen (`kind`, kleineres `limit`, weniger `include`) als
  viel laden.
- Eigene Antwort kurz: Aussage, Belege, Daten-Version, Hinweis auf offene
  Punkte.
