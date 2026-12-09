# Sync-Pipeline `spec-sync`

Die Pipeline übernimmt Inhalte aus gematik-Dokumenten als belegte Fakten und Modell-Einträge nach `data/`. Sie endet mit einem Pull Request; gemergt wird nur nach menschlicher Freigabe.

Maßgeblich sind [`playbooks/spec-sync.yaml`](../../playbooks/spec-sync.yaml) (Ablauf), [`.claude/commands/spec-sync.md`](../../.claude/commands/spec-sync.md) (Start und Eingaberegeln) und der Code in diesem Ordner. Weicht diese Datei davon ab, gelten sie.

## Start

```
/spec-sync [neu|spec|korrektur] [Text] [--paket <n>] [--stop-after <schritt|klaeren>]
```

`--paket <n>` wählt das Arbeitspaket (Standard 1), siehe Schritt 6. `--stop-after klaeren` klärt nur den Auftrag und legt keinen Lauf an.

**Ohne `--stop-after` endet der Lauf nach `verify`**, `data/` bleibt unverändert. Bis zum PR: `--stop-after pr`. Mit Review und Abnahme: `--stop-after abnahme`.

Das erste Wort ist ein Hinweis auf den Modus. Ein vager Satz wird vor dem Lauf geklärt, der Modus kann dabei mit deiner Bestätigung wechseln. Ohne Auftrag läuft `spec` über alle Quellen.

| Modus | Beispiel | Wirkung |
|---|---|---|
| `neu` | `/spec-sync neu Kartenterminal und Konnektor` | neue Quellen und Einträge |
| `spec` | `/spec-sync spec gemSpec_KT` | die TI hat sich geändert |
| `korrektur` | `/spec-sync korrektur F-KT-003 stimmt nicht` | wir hatten es falsch oder unvollständig |

## Ablauf auf einen Blick

Nur der Hauptweg, Nummern wie in der Tabelle „Schritte“ und im Playbook. Jeder Schritt kann anhalten, Einzelheiten im Diagramm darunter und unter „Haltepunkte“. Gestrichelt: mögliche Enden je nach `--stop-after`.

```mermaid
flowchart TD
    A(["Auftrag erteilen"]) --> K["klaeren<br/>(nur bei vagem Satz)"]
    K --> PP

    subgraph GA["A Lauf vorbereiten"]
        PP["prepare + preflight<br/>Arbeitsordner, Startprüfung"]
    end

    subgraph GB["B Quellen suchen und laden"]
        S1["1 triage"] --> S2["2 discover"] --> S3["3 scope"] --> S4["4 sources-check"] --> S5["5 sections"]
    end

    subgraph GC["C Fakten gewinnen und prüfen"]
        S6["6 extract"] --> S7["7 verify"] --> S8["8 propose"] --> S9["9 validate"] --> S10["10 pr"]
    end

    subgraph GD["D Ergebnis kontrollieren"]
        S11["11 review"] --> S12["12 fix"] --> S13["13 abnahme"]
    end

    PP --> S1
    S5 --> S6
    S10 --> S11
    S13 --> M(["Du gibst die Änderung frei: Merge"])

    S7 -. "Standardende" .-> E1(["Ende ohne --stop-after<br/>data/ unverändert"])
    S10 -. "--stop-after pr" .-> E2(["Ende mit PR"])
    S13 -. "--stop-after abnahme" .-> E3(["Ende nach Abnahme"])
```

## Verzweigungen und Haltepunkte

Rechteck: Schritt. Raute: Entscheidung. ★: Änderung geplant. „Warten“: Der Lauf hält an, ein Mensch entscheidet.

```mermaid
flowchart TD
    A(["Auftrag erteilen"]) --> K["Auftrag klären<br/>(nur bei vagem Satz)"]
    K --> Kq{"Auftrag oder<br/>nur Auskunft?"}
    Kq -- Auskunft --> Ende
    Kq -- Auftrag --> V

    subgraph GA["A Lauf vorbereiten"]
        V["Eigenen Arbeitsordner anlegen"] --> Q{"Ist alles startklar?"}
    end

    subgraph GB["B Quellen suchen und laden"]
        T["1 Auftrag verstehen ★"] --> Tq{"Auftrag klar?"}
        Tq -- ja --> D["2 Passende Dokumente suchen ★"]
        D --> Dq{"Neues Thema, aber<br/>kein Dokument gefunden?"}
        Dq -- nein --> S["3 Betroffene Daten bestimmen"]
        S --> Sq{"Quelle betroffen?"}
        Sq -- ja --> SC["4 Dokumente abrufen"]
        SC --> SCq{"Nur Aktualität geprüft<br/>und alles unverändert?"}
        SCq -- nein --> SE["5 Dokumente in Abschnitte teilen"]
    end

    subgraph GC["C Fakten gewinnen und prüfen"]
        E["6 Aussagen herauslesen ★"] --> Eq{"Nichts übersehen?"}
        Eq -- ja --> Ek{"Aussagen gefunden?"}
        Ek -- ja --> VE["7 Aussagen gegenprüfen ★"]
        VE --> VEq{"Widerspruch oder<br/>blockierende Frage?"}
        VEq -- nein --> St{"Nur bis zur Prüfung?<br/>Standard: ja"}
        St -- nein --> Q2{"Noch startklar?<br/>Veralteten Stand aktualisieren"}
        Q2 -- ja --> P["8 In die Daten einarbeiten ★"]
        P --> Pq{"Etwas Neues oder<br/>Geändertes?"}
        Pq -- ja --> VA["9 Daten technisch prüfen"]
        VA --> VAq{"Fehlerfrei?"}
        VAq -- "nein, einmal nachbessern" --> P
        VAq -- ja --> PR["10 Änderung vorschlagen"]
        PR --> PRq{"Vorschlag erstellt?"}
    end

    subgraph GD["D Ergebnis kontrollieren"]
        R["11 Änderung begutachten"] --> F["12 Fehler beheben"]
        F --> Fq{"Alles behoben?"}
        Fq -- ja --> N["Korrektur kontrollieren<br/>(Teil von 12)"]
        N --> Nq{"Richtig umgesetzt?"}
        Nq -- ja --> AB["13 Endkontrolle"]
        AB --> ABq{"Bestanden?"}
        ABq -- "nein: Punkte beheben" --> AB
    end

    Q -- ja --> T
    SE --> E
    PRq -- ja --> R
    ABq -- ja --> M(["Warten: Du gibst die Änderung frei"])

    Q -- nein --> X(["Anhalten, kein Agent startet"])
    Tq -- nein --> H(["Warten"])
    Dq -- ja --> H
    Eq -- nein --> H
    VEq -- ja --> H
    Q2 -- nein --> H
    PRq -- "nein, nur lokal" --> H
    Fq -- nein --> H
    Nq -- "nein, erneut beheben" --> H
    ABq -- "zweimal abgelehnt" --> H
    VAq -- "weiter fehlerhaft" --> Fail(["Gescheitert"])
    Sq -- "nein, sonst" --> Ende(["Fertig ohne Änderung"])
    Sq -- "nein, bei korrektur oder spec" --> H
    SCq -- "keine lesbar" --> H
    SCq -- ja --> Ende
    Ek -- nein --> Ende
    Pq -- nein --> Ende
    St -- ja --> Stop(["Anhalten, Zwischenstand zeigen"])
```

`--stop-after <schritt>` kann nach jedem Schritt anhalten, die restlichen Schritte stehen dann auf `skipped`. Den Lauf beginnt `prepare`, die Startprüfung darin heißt `preflight`.

## Schritte

Dateien ohne Pfadangabe liegen unter `runs/<id>/`. Der Link am Schritt führt zu seiner Erklärung. Hat der Schritt eigenen
Code, liegt er dort unter `umsetzung/` (macht den Schritt) bzw. `pruefung/` (prüft das Ergebnis). Vor Schritt 1 läuft die
[`vorbereitung`](src/main/kotlin/de/tiregelwerk/sync/vorbereitung/README.md), davor klärt
[`klaeren`](src/main/kotlin/de/tiregelwerk/sync/klaeren/README.md) einen vagen Satz. Befehle über mehrere Schritte liegen in
[`ablauf/`](src/main/kotlin/de/tiregelwerk/sync/ablauf/README.md), der gemeinsame Unterbau in [`gemeinsam/`](src/main/kotlin/de/tiregelwerk/sync/gemeinsam/README.md).

| # | Schritt | Wer | Aufgabe | Ergebnis |
|---|---|---|---|---|
| 1 | [`triage`](src/main/kotlin/de/tiregelwerk/sync/triage/README.md) ★ | Werkzeug, Hauptsitzung | Modus und Kennungen ableiten, Bereich und Stichworte ergänzen | `triage.yaml` |
| 2 | [`discover`](src/main/kotlin/de/tiregelwerk/sync/discover/README.md) ★ | Werkzeug, Hauptsitzung, `lueckenpruefer` | Katalog bauen, im Modus `neu` Dokumente wählen oder begründet ausschließen, Lücken prüfen | `catalog.yaml`, `selection.yaml`, `selection-review.yaml` |
| 3 | [`scope`](src/main/kotlin/de/tiregelwerk/sync/scope/README.md) | Werkzeug | betroffene Quellen und Einträge bestimmen | `scope.yaml` |
| 4 | [`sources-check`](src/main/kotlin/de/tiregelwerk/sync/sourcescheck/README.md) | Werkzeug | abrufen, Version auflösen, Hash vergleichen | `sources.yaml` |
| 5 | [`sections`](src/main/kotlin/de/tiregelwerk/sync/sections/README.md) | Werkzeug | neue und geänderte Dokumente (bei `korrektur` auch unveränderte) in Abschnitte und Anforderungen zerlegen | `text/<quelle>/` |
| 6 | [`extract`](src/main/kotlin/de/tiregelwerk/sync/extract/README.md) ★ | `extractor`, Werkzeug `coverage` | Fakt-Kandidaten mit Prüfzitat, Abdeckung messen | `candidates.yaml`, `coverage.yaml`, `coverage-result.yaml` |
| 7 | [`verify`](src/main/kotlin/de/tiregelwerk/sync/verify/README.md) ★ | Werkzeug `locate`, `gegenpruefer` | Zitat finden, unabhängig widersprechen | `located.yaml`, `verified.yaml` |
| 8 | [`propose`](src/main/kotlin/de/tiregelwerk/sync/propose/README.md) ★ | Werkzeug `assign-ids`, `bearbeiter` | IDs vergeben, Belegtes einarbeiten | `fact-ids.yaml`, `data/`, `proposal.md` |
| 9 | [`validate`](src/main/kotlin/de/tiregelwerk/sync/validate/README.md) | Hauptsitzung | `./gradlew check` und Validator | |
| 10 | [`pr`](src/main/kotlin/de/tiregelwerk/sync/pr/README.md) | Werkzeug | Branch und Pull Request mit Prüfbericht | PR |
| 11 | [`review`](src/main/kotlin/de/tiregelwerk/sync/review/README.md) | `pruefer` | eine Review-Runde gegen `rules/daten.md` | `review/<pr>.yaml` (nur lokal) |
| 12 | [`fix`](src/main/kotlin/de/tiregelwerk/sync/fix/README.md) | `bearbeiter` | alle Befunde beheben | |
| 13 | [`abnahme`](src/main/kotlin/de/tiregelwerk/sync/abnahme/README.md) | `abnahme` | feste Checkliste `rules/abnahme.md` | |

### 2 `discover` im Detail

- Einstiegsseiten stehen in [`rules/discover.yaml`](../../rules/discover.yaml).
- Gesammelt werden Links der Form `/docs/<Typ>/<Typ>_<Name>/` auf erlaubten Hosts. Links aus Navigation, Kopf und Fuß zählen nicht.
- Die höchste Version wird nur aufgelöst, wenn Titel oder URL ein Stichwort enthält (Teilstring, keine Volltextsuche). Solche Einträge tragen `hit: true`.
- Die Hauptsitzung nimmt jeden Treffer auf (`selected`) oder schließt ihn aus (`excluded`), beides mit Grund. Andere Einträge darf sie ebenfalls wählen.
- Der Agent `lueckenpruefer` sieht Auftrag, Katalog und Auswahl und meldet Lücken (`selection-review.yaml`), auch Ausschlüsse ohne tragfähigen Grund. Die Hauptsitzung entscheidet jede Lücke einmal; eine zweite Prüfung gibt es nicht.
- `check --step triage` prüft, dass jeder Treffer und jede Lücke entschieden ist.
- Schlägt die Auflösung fehl (Abruffehler oder kein gültiger Versionslink), bleibt der Eintrag unversioniert; `discover` gibt je Eintrag eine Warnung mit Titel, URL und Ursache aus.
- Die Auswahl hat keine feste Größe: Jedes aktuelle, relevante Dokument wird aufgenommen. Anzahl oder Umfang ist kein Ausschlussgrund, große Auswahlen teilt `extract` in Arbeitspakete.

### 6 `extract`: Arbeitspakete

- `agent-input` teilt die passenden Abschnitte aller Quellen in Dokumentreihenfolge in Pakete zu höchstens 15 Abschnitten (`packages.yaml`). Große Dokumente verteilen sich so auf mehrere Pakete.
- Ein Lauf bearbeitet genau ein Paket (`--paket <n>`, Standard 1). Statt anzuhalten, nennt der Prüfbericht die offenen Pakete.
- `check --step extract` lässt höchstens 15 gelesene Abschnitte zu.
- Folgeläufe startet heute ein Mensch mit demselben Auftrag und `--paket <n>`. Gleiche Stichworte und Quellversionen ergeben dieselben Pakete.

### 6 `extract`: Abdeckung

- `coverage` prüft je gelesenem Abschnitt jede Anforderung und den Text ohne Anforderung: vor der ersten Kopfzeile, nach der Endmarke `[<=]` oder im ganzen Abschnitt, wenn er keine Anforderung hat.
- Text ohne Anforderung zählt ab 10 Wörtern. Er ist aufgenommen (ein Kandidat liegt dort), verworfen (`rejectedText` mit Grund) oder offen. Offen hält den Lauf an.
- `locate` ordnet Text nach `[<=]` keiner Anforderung zu.

### Urteile in `verify`

`belegt`, `teilweise`, `nicht_belegt`, `widersprüchlich`, `nicht_auffindbar`. Nach `data/` kommen nur `belegt` und `teilweise` mit Ersatzaussage.

## Beispiel: eGK aufnehmen

Veranschaulichung, kein echter Lauf.

1. `/spec-sync neu eGK --stop-after verify`
2. `triage` setzt Modus `neu` und Stichworte wie `eGK`, `elektronische Gesundheitskarte`.
3. `discover` findet passende Dokumente; gewählt wird jedes aktuelle, relevante davon.
4. `scope`, `sources-check`, `sections` laden sie in fester Version und zerlegen sie.
5. `extract` schreibt Kandidaten, `verify` prüft sie.
6. Der Lauf endet. Unter `runs/<id>/` stehen Kandidaten und Urteile zur Ansicht.

## Haltepunkte

Der Lauf wartet unter anderem, wenn:

- Modus oder Bereich unklar sind oder kein Dokument passt (bei einem vagen Satz fragt vorher die Klärung, ohne dass ein Lauf entsteht),
- bei `korrektur` oder `spec` keine Quelle betroffen ist (bei `spec` mit der Frage, ob `neu` gemeint ist) oder bei `korrektur` nichts vom Bestand abweicht,
- keine Quelle lesbar ist,
- die Abdeckung Lücken hat,
- eine Aussage widersprüchlich ist oder eine blockierende Frage offen bleibt,
- ein Gate rot ist.

Bei `propose` gilt: Als Abweichung zählt auch ein `neu`-Kandidat, der nach den Regeln der Lücke übernommen wird.

Alle Haltepunkte stehen je Schritt im Playbook (`haltepunkt`). Status je Schritt: `pending`, `running`, `done`, `failed`, `waiting_for_human`, `skipped`.

## Einen Schritt allein prüfen

Du musst nicht jedes Mal die ganze Pipeline starten. Je nachdem, was du prüfen willst, gibt es einen kürzeren Weg.

| Was | Befehl | Was dabei passiert |
|---|---|---|
| Nur die Klärung eines vagen Satzes | `/spec-sync --stop-after klaeren <Satz>` | Kein Lauf und kein Worktree, am Ende steht der fertige Auftrag |
| Nur die Belege zu einem Satz | `./gradlew -q :tooling:sync:run --args="find --text '<Satz>'"` | YAML aus `data/`, ohne LLM |
| Die Pipeline bis zu einem Schritt | `/spec-sync <Auftrag> --stop-after <schritt>` | Echter Lauf, der danach anhält, `data/` bleibt unverändert |
| Alle Schritte ohne Netz und LLM | `dry-run --run <id> --fixtures <verzeichnis> --root <repo> --stop-after <schritt>` | Feste Dateien statt LLM, siehe `src/test/resources/dryrun` |
| Ein einzelnes Script eines Schritts | zum Beispiel `triage --run <id> --root <worktree>` und danach `check --run <id> --step triage --root <worktree>` | Nur dieses Werkzeug, die Befehle stehen unter „Werkzeuge“ |
| Die Tests eines Schritts | `./gradlew :tooling:sync:test --tests 'de.tiregelwerk.sync.<ordner>.*'` | `<ordner>` ist der Ordner des Schritts, zum Beispiel `klaeren`, `vorbereitung` oder `triage` |

Alles Genauere steht in der README des jeweiligen Schritts. Die der Klärung beschreibt unter „Allein ausprobieren“ drei Wege mit Beispielen.

## Werkzeuge

```
./gradlew -q :tooling:sync:run --args="<befehl> --run <id> --root <worktree>"
```

| Befehl | Zweck |
|---|---|
| `find` | Belege zu einem vagen Satz in `data/` (vor dem Lauf, ohne `--run`) |
| `prepare` | Lauf-ID, Worktree, Startprüfung, Laufstatus (im Haupt-Checkout, ohne `--run`) |
| `preflight` | Vorbedingungen prüfen (ohne `--run`) |
| `triage` | Modus, Kennungen und Quellen aus dem Auftrag ableiten (Schritt 1) |
| `run-state` | Status eines Schritts festhalten |
| `discover`, `scope`, `sources-check`, `sections` | Schritte 2 bis 5 |
| `agent-input` | Auftrag für `extractor`, `gegenpruefer`, `bearbeiter` erzeugen |
| `check` | Ausgabe von `triage`, `extract`, `verify` prüfen |
| `coverage`, `locate`, `assign-ids` | Abdeckung, Fundstellen, Fakt-IDs |
| `pr` | Branch und Pull Request |
| `split` | aus einem Lauf einen Teil-Lauf mit ausgewählten Quellen anlegen (nicht Teil von `/spec-sync`) |
| `check-updates` | neue Quellen und Versionen erkennen (kein `--run`) |
| `dry-run` | Üben ohne Netz und LLM: `dry-run --run <id> --fixtures <verzeichnis> --root <repo>` (Beispiel-Fixtures: `src/test/resources/dryrun`) |

Rechte der Agents: [`.claude/rechte.md`](../../.claude/rechte.md).

## Geplant ★

Noch **nicht umgesetzt**, Einzelheiten in [#81](https://github.com/jurie2000/ti-regelwerk/issues/81). Ein ★ in der Tabelle „Schritte“ heißt: Dieser Schritt soll sich ändern.

**Pflege:** Wer einen Punkt umsetzt, passt im selben PR die Beschreibung oben an und entfernt die Zeile hier. Ein ★ in der Tabelle entfällt, sobald hier keine Zeile mehr diesen Schritt nennt.

| ★ Geplant | Betrifft | Heute |
|---|---|---|
| Vorlage: vage Aussage in ein festes Format überführen | `triage` | freie Übersetzung des Auftrags |
| Produkttypsteckbriefe auswerten | `discover` | Vergleich von Titel und URL |
| Pakete und Schritte nacheinander, nichts parallel | Ablauf | Folgelauf je Paket von Hand mit `--paket <n>` |
| Fortschritt je Abschnitt: offen, erledigt, begründet verworfen | `extract`, `propose` | Abdeckung nur je Lauf |
| Neue Dokumentversion: geänderte Stellen trotz vorhandener Fakten erneut prüfen | `extract`, `propose` | kein Fortschritt je Abschnitt |
| Relevanzkriterium mit begründetem Verwerfen | `extract`, `verify` | kein Kriterium |
| Dopplungen gegen alle Fakten prüfen, nur Widersprüche erneut behandeln | `propose` | nur innerhalb derselben Quelle |
| Mehrere Quellen je Fakt | `propose`, Schema | eine Quelle je Fakt |
| Fundstellen-Verzeichnis je Abschnitt, auch in `ti.sqlite` und der MCP-Suche | `propose`, Build, MCP | nicht vorhanden |
| Graph-RAG: fehlende Teile ergänzen | MCP | Suche und Navigation teilweise vorhanden |

Später: vorhandene Fakten nach dem Relevanzkriterium prüfen ([#80](https://github.com/jurie2000/ti-regelwerk/issues/80)).
