# 1 discover

Nur im Modus `neu`: baut den Katalog möglicher Dokumente und wählt die passenden aus. In `spec` und `korrektur` wird
der Schritt übersprungen.

**Eingabe:** `auftrag.yaml`, [`rules/discover.yaml`](../../../../../../../../../rules/discover.yaml)
**Ausgabe:** `catalog.yaml`, `selection.yaml`, `selection-review.yaml`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Was der Schritt macht

`discover` entscheidet, welche Dokumente es gibt. Ihren Inhalt wertet der Schritt nicht aus: Erst `extract` liest, was
darin steht, nach der Kette `fetch` → `sections` → `extract`.

Zuerst baut ein Kotlin-Tool den Katalog, ganz ohne LLM. Es ruft die drei festen Übersichtsseiten aus
`rules/discover.yaml` ab (Spezifikationsübersicht, Produkttypsteckbriefe, Release-Pakete) und nimmt nur die Links auf
Dokumentseiten mit, jeweils Titel und URL. Dann vergleicht es jeden Titel und jeden URL-Pfad (nicht den Host) mit den `keywords` und
`sourceHints` des Auftrags. Enthält einer ein solches Wort, bekommt der Eintrag `hit: true`. Nur bei Treffern ruft das
Tool zusätzlich die Dokumentseite auf und löst die neueste Version auf, etwa `gemSpec_KT_V3.17.1`. Das Ergebnis ist
`catalog.yaml`. Trifft ein Stichwort mehr als die Hälfte des Katalogs (ab 10 Einträgen), warnt `discover`, weil es nichts eingrenzt.

Danach wählt das LLM mit dem Skill `spec-sync-discover` aus dem Katalog: je Dokument aufnehmen oder ausschließen, mit
einem Satz Begründung, der auf den Bereich des Auftrags Bezug nimmt. Jeden Treffer muss es entscheiden. Es darf nur
Dokumente aus dem Katalog nehmen, nie URLs aus dem Gedächtnis. Das Ergebnis ist `selection.yaml`.

Zuletzt sucht der Agent `lueckenpruefer` als unabhängige zweite Sicht, was fehlt, etwa eine Gegenstelle oder ein
übergreifendes Dokument, und ob jeder Ausschluss trägt. Das LLM entscheidet jede gemeldete Lücke einmal.

**Nur im Modus `neu`.** Den Katalog braucht allein die Auswahl neuer Quellen. In `spec` und `korrektur` stammen die
Quellen aus `data/`; das Tool meldet „übersprungen“ und ruft nichts ab.

## Umsetzung

Alles nur im Modus `neu`:

1. Script `discover` (`umsetzung/Discover.kt`): sammelt Dokumentlinks und markiert Treffer mit `hit`. In `spec` und
   `korrektur` meldet es „übersprungen“.
2. LLM (Skill `spec-sync-discover`): jeden Treffer wählen oder begründet ausschließen.
3. Agent `lueckenpruefer`: sucht Lücken in der Auswahl. Das LLM entscheidet jede Lücke einmal.

## Prüfung

Script `check --step discover` (`pruefung/SelectionCheck.kt`): jeder Treffer und jede Lücke ist entschieden und
begründet, ausgeschlossene und als Lücke genannte URLs stehen im Katalog, im Modus `neu` ist die Lückenprüfung gelaufen.

**Nicht geprüft:** ob die Begründungen inhaltlich stimmen.

## Wer liest das Ergebnis

`fetch` übernimmt die gewählten Dokumente als neue Quellen (über `scope`).

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
