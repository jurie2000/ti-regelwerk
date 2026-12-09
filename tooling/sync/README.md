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

Nur der Hauptweg, Nummern wie in der Tabelle „Schritte“ und im Playbook. Jeder Schritt kann anhalten, siehe „Haltepunkte“. Gestrichelt: mögliche Enden je nach `--stop-after`; ohne die Option endet der Lauf nach `verify` mit unverändertem `data/`. Der Merge folgt erst nach deiner Freigabe.

```mermaid
flowchart TD
    A(["Auftrag erteilen"]) --> K["klaeren"]
    K --> PP

    subgraph GA["A Lauf vorbereiten"]
        PP["prepare, preflight"]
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
    S13 --> M(["Merge"])

    S7 -. "ohne --stop-after" .-> E1(["Ende"])
    S10 -. "--stop-after pr" .-> E2(["Ende"])
    S13 -. "--stop-after abnahme" .-> E3(["Ende"])
```

`--stop-after <schritt>` kann nach jedem Schritt anhalten, die restlichen Schritte stehen dann auf `skipped`.

## Schritte

Dateien ohne Pfadangabe liegen unter `runs/<id>/`. Der Link am Schritt führt zu seiner Erklärung. Hat der Schritt eigenen
Code, liegt er dort unter `umsetzung/` (macht den Schritt) bzw. `pruefung/` (prüft das Ergebnis). Die Spalte „Eingabe“
zeigt, was ein Schritt aus den Ergebnissen davor liest. Befehle über mehrere Schritte liegen in
[`ablauf/`](src/main/kotlin/de/tiregelwerk/sync/ablauf/README.md), der gemeinsame Unterbau in [`gemeinsam/`](src/main/kotlin/de/tiregelwerk/sync/gemeinsam/README.md).

| # | Schritt | Wer | Aufgabe | Eingabe | Ergebnis |
|---|---|---|---|---|---|
| – | [`klaeren`](src/main/kotlin/de/tiregelwerk/sync/klaeren/README.md) | Skill `spec-sync-klaeren`, Werkzeug `find` | macht aus einem vagen oder falschen Satz einen bestätigten Auftrag für `triage`: vergleicht ihn mit `data/` und fragt gezielt nach, oder gibt nur eine Auskunft; entfällt bei eindeutigem Auftrag | Satz des Nutzers, `data/` | bestätigter Auftrag oder Auskunft ohne Lauf |
| – | [`prepare`](src/main/kotlin/de/tiregelwerk/sync/vorbereitung/README.md), `preflight` | Werkzeug | bereiten die Arbeitsumgebung für alle Schritte vor: Lauf-ID und eigener Worktree; prüfen, dass Pipeline und Daten dem Stand von `origin/main` entsprechen und die Hook-Sperren der Agents wirken | Auftrag | Lauf-ID, Worktree, `state.json` |
| 1 | [`triage`](src/main/kotlin/de/tiregelwerk/sync/triage/README.md) | Werkzeug, Hauptsitzung | Modus und Kennungen ableiten, Bereich und Stichworte ergänzen | `auftrag` aus `state.json` | `triage.yaml` |
| 2 | [`discover`](src/main/kotlin/de/tiregelwerk/sync/discover/README.md) | Werkzeug, Hauptsitzung, `lueckenpruefer` | Katalog bauen, im Modus `neu` Dokumente wählen oder begründet ausschließen, Lücken prüfen | `triage.yaml`, `rules/discover.yaml` | `catalog.yaml`, `selection.yaml`, `selection-review.yaml` |
| 3 | [`scope`](src/main/kotlin/de/tiregelwerk/sync/scope/README.md) | Werkzeug | betroffene Quellen und Einträge bestimmen | `triage.yaml`, `selection.yaml`, `data/` | `scope.yaml` |
| 4 | [`sources-check`](src/main/kotlin/de/tiregelwerk/sync/sourcescheck/README.md) | Werkzeug | abrufen, Version auflösen, Hash vergleichen | `scope.yaml` | `sources.yaml` |
| 5 | [`sections`](src/main/kotlin/de/tiregelwerk/sync/sections/README.md) | Werkzeug | neue und geänderte Dokumente (bei `korrektur` auch unveränderte) in Abschnitte und Anforderungen zerlegen | `sources.yaml`, `scope.yaml` | `text/<quelle>/` |
| 6 | [`extract`](src/main/kotlin/de/tiregelwerk/sync/extract/README.md) | `extractor`, Werkzeug `coverage` | Fakt-Kandidaten mit Prüfzitat, Abdeckung messen | `text/`, ein Arbeitspaket | `candidates.yaml`, `coverage.yaml`, `coverage-result.yaml` |
| 7 | [`verify`](src/main/kotlin/de/tiregelwerk/sync/verify/README.md) | Werkzeug `locate`, `gegenpruefer` | Zitat finden, unabhängig widersprechen | `candidates.yaml`, `text/` | `located.yaml`, `verified.yaml` |
| 8 | [`propose`](src/main/kotlin/de/tiregelwerk/sync/propose/README.md) | Werkzeug `assign-ids`, `bearbeiter` | IDs vergeben, Belegtes einarbeiten | `candidates.yaml`, `verified.yaml`, `located.yaml`, `text/`, `triage.yaml`, `sources.yaml`, `scope.yaml`, `data/` | `fact-ids.yaml`, `data/`, `proposal.md` |
| 9 | [`validate`](src/main/kotlin/de/tiregelwerk/sync/validate/README.md) | Hauptsitzung | `./gradlew check` und Validator | `data/` | Meldungen |
| 10 | [`pr`](src/main/kotlin/de/tiregelwerk/sync/pr/README.md) | Werkzeug | Branch und Pull Request mit Prüfbericht | `data/`, `proposal.md`, Ergebnisse des Laufs | PR, `pruefbericht.md` |
| 11 | [`review`](src/main/kotlin/de/tiregelwerk/sync/review/README.md) | `pruefer` | eine Review-Runde gegen `rules/daten.md` | PR | `review/<pr>.yaml` (nur lokal) |
| 12 | [`fix`](src/main/kotlin/de/tiregelwerk/sync/fix/README.md) | `bearbeiter` | alle Befunde beheben | PR, `review/<pr>.yaml` | berichtigte `data/`, `status` und `nachweis` in `review/<pr>.yaml` |
| 13 | [`abnahme`](src/main/kotlin/de/tiregelwerk/sync/abnahme/README.md) | `abnahme` | feste Checkliste `rules/abnahme.md` | PR, `review/<pr>.yaml` | abgenommen oder abgelehnt mit Punkten |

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
