# Datenvertrag

Die eine Quelle für den Aufbau aller Einträge in `data/`. Ein Eintrag zum
Kartenterminal sieht genauso aus wie einer zum E-Rezept-Fachdienst.

- Die Form (Felder, Typen, Enums, Muster) legt `schema/*.json` fest.
  Diese Datei legt fest, was das Schema nicht ausdrücken kann: Reihenfolge,
  Formeln für Texte, Namen, Status, Körnung.
- Begriffe und verbotene Wörter stehen in `rules/vocabulary.yaml`.
- Je Eintragsart gibt es einen Mustereintrag in `rules/referenz/`.
- Regeln mit **[Lint]** prüft die Maschine (Validator, ab R-002), der Rest
  ist Checkliste für den `pruefer`.
- Geändert wird diese Datei nur in einem eigenen PR der Art `regeln`.

## Allgemein

- **[Lint]** Felder stehen in der Reihenfolge der Tabelle ihrer Art.
  Pflichtfelder fehlen nie, optionale Felder ohne Wert werden weggelassen
  (kein `null`, keine leere Liste).
- **[Lint]** `lastChange`, `a` und `b` stehen als Flow-Map in einer Zeile,
  `aliases`, `basedOn` und `subjects` als Flow-Liste. `steps`, `previous`
  und `deadlines` stehen als Block-Liste.
- **[Lint]** `summary` ist ein Satz in einer Zeile, endet mit Punkt,
  höchstens 120 Zeichen.
- **[Lint]** Texte (`name`, `summary`, `statement`, `description`, `note`)
  enthalten kein verbotenes Synonym, kein verbotenes Wort und keinen
  verbotenen Anfang aus `rules/vocabulary.yaml`.
- Texte nennen Komponenten mit ihrem `name`, nie mit einem Alias oder einer
  ID. Abkürzungen stehen nur in `aliases`. Ausnahme: Die `statement` eines
  Fakts darf eine ausgeschriebene Kurzform nennen, die in `aliases` der
  Komponente steht (z. B. „Kartenterminal“ für eHealth-Kartenterminal).
- Präsens, Aktiv, ohne Wertung. Was ab einem Datum gilt, steht in
  `validFrom`, nicht im Text.

## Komponente

Datei `data/model/components/<id>.yaml`.

| Reihenfolge | Feld | Pflicht |
|---|---|---|
| 1 | `id` | ja |
| 2 | `name` | ja |
| 3 | `kind` | ja |
| 4 | `summary` | ja |
| 5 | `description` | nein |
| 6 | `aliases` | bei `device` und `service` |
| 7 | `basedOn` | ja |
| 8 | `status` | ja |
| 9 | `validFrom` | ja |
| 10 | `validUntil` | nein |
| 11 | `revision` | ja |
| 12 | `lastChange` | ja |
| 13 | `previous` | nein |

### summary (Komponente)

Formel: `<Verb im Präsens, 3. Person Singular> <Objekt> ….`

- **[Lint]** Beginnt mit einem großgeschriebenen Verb, nicht mit Artikel
  oder dem `name` der Komponente.
- Kein Subjekt: Der Satz beschreibt, was die Komponente tut, nicht was sie ist.
- Gut: „Liest Karten und ist mit genau einem Konnektor gepairt.“
- Schlecht: „Kartenterminal, das …“ (Substantiv statt Verb),
  „Das eHealth-Kartenterminal liest …“ (Subjekt).

### name und id (Komponente)

- `name` ist die Bezeichnung der gematik, wie sie in `rules/vocabulary.yaml`
  unter `terms` steht. Fehlt der Begriff dort, wird er im selben PR mit
  Quelle ergänzt (PR-Art `regeln` ist dafür nicht nötig, solange nur ein
  Begriff mit Beleg dazukommt). Der PR-Text nennt die neuen Begriffe;
  bestehende ändert nur ein `regeln`-PR.
- **[Lint]** `id` ist Kebab-Case des `name`: Kleinbuchstaben, ä/ö/ü zu
  ae/oe/ue, ß zu ss, alles außer a-z0-9 wird `-`, mehrfache `-` zu einem,
  keine `-` am Anfang und Ende.
- Eine vorhandene `id` bleibt, auch wenn sie der Regel nicht folgt (IDs
  ändern sich nie). Der Lint kennt dafür eine Ausnahmeliste in
  `rules/vocabulary.yaml` (`legacyIds`).

## Verbindung

Datei `data/model/connections/<id>.yaml`.

| Reihenfolge | Feld | Pflicht |
|---|---|---|
| 1 | `id` | ja |
| 2 | `a` | ja |
| 3 | `b` | ja |
| 4 | `protocol` | ja |
| 5 | `summary` | ja |
| 6 | `description` | nein |
| 7 | `basedOn` | ja |
| 8 | `status` | ja |
| 9 | `validFrom` | ja |
| 10 | `validUntil` | nein |
| 11 | `revision` | ja |
| 12 | `lastChange` | ja |
| 13 | `previous` | nein |

### summary (Verbindung)

Formel: `<name A> und <name B> sprechen <protocol> über <Netz>.`

- **[Lint]** Enthält den Wert von `protocol` wörtlich.
- A und B in der Reihenfolge von `a` und `b`, jeweils mit `name`.
- `über <Netz>` nur, wenn ein Fakt das Netz belegt; sonst entfällt der Teil.
- Gut: „Konnektor und eHealth-Kartenterminal sprechen SICCT über das LAN.“

### id (Verbindung)

- **[Lint]** `<id von a>-<id von b>`.

## Ablauf

Datei `data/model/flows/<id>.yaml`.

| Reihenfolge | Feld | Pflicht |
|---|---|---|
| 1 | `id` | ja |
| 2 | `name` | ja |
| 3 | `summary` | ja |
| 4 | `description` | nein |
| 5 | `steps` | ja |
| 6 | `basedOn` | ja |
| 7 | `status` | ja |
| 8 | `validFrom` | ja |
| 9 | `validUntil` | nein |
| 10 | `revision` | ja |
| 11 | `lastChange` | ja |
| 12 | `previous` | nein |

Felder je Schritt in dieser Reihenfolge: `n`, `from`, `to`, `via`,
`message`, `basedOn`.

### summary (Ablauf)

Formel: `<Wer> <tut was> <womit>.`

- `Wer` ist die Komponente, die den Ablauf startet, mit bestimmtem Artikel
  und `name`.
- Gut: „Der Konnektor liest eine Karte über das eHealth-Kartenterminal aus.“

### name und id (Ablauf)

- `name` beschreibt den Vorgang als Substantivgruppe („Karte lesen“,
  „Initiales Pairing“), ohne Komponentennamen, wenn `steps` sie ohnehin nennen.
- **[Lint]** `id` ist Kebab-Case des `name` (wie bei der Komponente).

## Regel

Datei `data/model/rules/<id>.yaml`.

| Reihenfolge | Feld | Pflicht |
|---|---|---|
| 1 | `id` | ja |
| 2 | `kind` | ja |
| 3 | `summary` | ja |
| 4 | `description` | nein |
| 5 | `subjects` | ja |
| 6 | `basedOn` | ja |
| 7 | `status` | ja |
| 8 | `validFrom` | ja |
| 9 | `validUntil` | nein |
| 10 | `revision` | ja |
| 11 | `lastChange` | ja |
| 12 | `previous` | nein |

### summary (Regel)

Formel: `<Artikel> <name des ersten subject> <Aussage>.`

- Ein Aussagesatz, Subjekt ist das erste Element von `subjects`.
- `constraint`: was gelten muss. `exclusion`: was nicht zusammen geht.
- Gut: „Ein eHealth-Kartenterminal unterhält gleichzeitig Verbindungen zu
  höchstens einem Konnektor.“

### id (Regel)

- **[Lint]** Beginnt mit `<id des ersten subject>-`, danach ein Kurzname aus
  2 bis 4 Wörtern in Kebab-Case.

## Fakt

Datei `data/facts/<source>.yaml`, Liste.

| Reihenfolge | Feld | Pflicht |
|---|---|---|
| 1 | `id` | ja |
| 2 | `source` | ja |
| 3 | `section` | ja |
| 4 | `statement` | ja |
| 5 | `status` | nein |
| 6 | `locator` | nein |
| 7 | `revision` | ja |
| 8 | `lastChange` | ja |

### statement (Fakt)

Ein Aussagesatz in eigenen Worten.

- **[Lint]** Endet mit Punkt, höchstens 300 Zeichen, kein verbotener Anfang.
- **[Lint]** Keine großgeschriebenen Schlüsselwörter der Spec (`MUSS`,
  `SOLL`, `DARF`, `KANN`): Sie zeigen kopierten Spec-Text.
- Genau eine Aussage. Zwei Aussagen sind zwei Fakten.
- Subjekt ist ein Begriff aus `rules/vocabulary.yaml`, mit bestimmtem oder
  unbestimmtem Artikel. Eine Bedingung darf vorne stehen
  („Beim initialen Pairing …“).
- Aussagen über benannte Tabellen, Status-Codes und Begriffsbestimmungen der
  Quelle dürfen diese als Subjekt haben.
- Ohne Kontext verständlich: kein „dieser“, „dort“, „wie oben“, keine
  Abschnittsverweise im Text (der steht in `section`). Anforderungs-IDs
  (z. B. `TIP1-A_3190`) dürfen im Text stehen; sie ersetzen nicht das Feld
  `locator.requirement`.

## Quelle

Datei `data/sources/<id>.yaml`.

| Reihenfolge | Feld | Pflicht |
|---|---|---|
| 1 | `id` | ja |
| 2 | `factPrefix` | ja |
| 3 | `title` | ja |
| 4 | `url` | ja |
| 5 | `version` | ja |
| 6 | `retrieved` | ja |
| 7 | `sha256` | ja |
| 8 | `deadlines` | nein |
| 9 | `revision` | ja |
| 10 | `lastChange` | ja |

- `title` ist der Titel der Quelle, wie ihn die gematik auf der
  Dokumentseite nennt.
- `url` zeigt auf die aufgelöste Version, nie auf `latest`.

## previous

- Felder je Stand in dieser Reihenfolge: `validFrom`, `validUntil`, danach
  nur die geänderten Felder in der Reihenfolge ihrer Art, zuletzt `basedOn`
  und `status`.
- Neuester alter Stand zuerst.

## Status

| Status | Wann |
|---|---|
| `bestätigt` | Ein Fakt in `basedOn` trägt die Aussage direkt, ohne Auslegung. |
| `plausibel` | Die Fakten tragen die Aussage zusammen oder nur mit Auslegung. Oder ein Pflichtteil fehlt der Belegung (z. B. `aliases` ohne belegte Schreibweise). |
| `offen` | Kein Fakt trägt die Aussage. |
| `entfallen` | Die Aussage gilt nicht mehr (mit `validUntil`). |

## Körnung

- Ein Fakt ist eine Aussage.
- Eine Komponente ist ein Produkttyp der gematik. Keine Hersteller, keine
  Produkte, keine Varianten als eigene Komponente. Eine Variante steht in
  `description` oder wird als offener Punkt gemeldet.
- Eine Verbindung verbindet genau zwei Komponenten über ein Protokoll.
- Ein Schritt im Ablauf ist eine Nachricht von `from` an `to`.

## Verboten

- **[Lint]** Wertungen, Zukunft ohne Frist und Verweise (Liste
  `forbiddenWords` in `rules/vocabulary.yaml`).
- Neue Felder, neue Enum-Werte oder neue Formeln ohne eigenen PR, der
  Schema, Validator, Test und diese Datei ändert.
