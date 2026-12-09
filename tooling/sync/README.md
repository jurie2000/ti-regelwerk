# Sync-Pipeline `spec-sync`

Die Pipeline übernimmt Inhalte aus gematik-Dokumenten als belegte Fakten und Modell-Einträge nach `data/`. Sie endet mit einem Pull Request; gemergt wird nur nach menschlicher Freigabe.

Maßgeblich sind [`playbooks/spec-sync.yaml`](../../playbooks/spec-sync.yaml) (Ablauf), [`.claude/commands/spec-sync.md`](../../.claude/commands/spec-sync.md) (Start und Eingaberegeln) und der Code in diesem Ordner. Weicht diese Datei davon ab, gelten sie.

## Start

```
/spec-sync [neu|spec|korrektur] [Text] [--paket <n>] [--stop-after <schritt|klaeren>]
```

`--paket <n>` wählt das Arbeitspaket (Standard 1), siehe Schritt 5. `--stop-after klaeren` klärt nur den Auftrag und legt keinen Lauf an.

**Ohne `--stop-after` endet der Lauf nach `verify`**, `data/` bleibt unverändert. Bis zum PR: `--stop-after pr`. Mit Review und Abnahme: `--stop-after abnahme`.

Das erste Wort ist ein Hinweis auf den Modus. `klaeren` macht vor dem Lauf aus dem Satz den fertigen Auftrag mit Modus, Kennungen, Bereich und Stichworten, der Modus kann dabei mit deiner Bestätigung wechseln. Ohne Satz läuft `spec` über alle Quellen.

| Modus | Beispiel | Wirkung |
|---|---|---|
| `neu` | `/spec-sync neu Kartenterminal und Konnektor` | neue Quellen und Einträge |
| `spec` | `/spec-sync spec gemSpec_KT` | die TI hat sich geändert |
| `korrektur` | `/spec-sync korrektur F-KT-003 stimmt nicht` | wir hatten es falsch oder unvollständig |

## Ablauf auf einen Blick

Nur der Hauptweg, Nummern wie in der Tabelle „Schritte“ und im Playbook. Jeder Schritt kann anhalten, die Haltepunkte stehen je Schritt im Playbook. Gestrichelt: mögliche Enden je nach `--stop-after`; ohne die Option endet der Lauf nach `verify` mit unverändertem `data/`. Der Merge folgt erst nach deiner Freigabe.

```mermaid
flowchart TD
    A(["Satz eingeben"]) --> K["klaeren"]
    K --> PP

    subgraph GA["A Lauf vorbereiten"]
        PP["prepare, preflight"]
    end

    subgraph GB["B Quellen suchen und laden"]
        S1["1 discover"] --> S2["2 scope"] --> S3["3 sources-check"] --> S4["4 sections"]
    end

    subgraph GC["C Fakten gewinnen und prüfen"]
        S5["5 extract"] --> S6["6 verify"] --> S7["7 propose"] --> S8["8 validate"] --> S9["9 pr"]
    end

    subgraph GD["D Ergebnis kontrollieren"]
        S10["10 review"] --> S11["11 fix"] --> S12["12 abnahme"]
    end

    PP --> S1
    S4 --> S5
    S9 --> S10
    S12 --> M(["Merge"])

    S6 -. "ohne --stop-after" .-> E1(["Ende"])
    S9 -. "--stop-after pr" .-> E2(["Ende"])
    S12 -. "--stop-after abnahme" .-> E3(["Ende"])
```

`--stop-after <schritt>` kann nach jedem Schritt anhalten, die restlichen Schritte stehen dann auf `skipped`.

## Schritte

Dateien ohne Pfadangabe liegen unter `runs/<id>/`. Der Link am Schritt führt zu seiner Erklärung. Hat der Schritt eigenen
Code, liegt er dort unter `umsetzung/` (macht den Schritt) bzw. `pruefung/` (prüft das Ergebnis). Die Spalte „Eingabe“
zeigt, was ein Schritt aus den Ergebnissen davor liest. Befehle über mehrere Schritte liegen in
[`ablauf/`](src/main/kotlin/de/tiregelwerk/sync/ablauf/README.md), der gemeinsame Unterbau in [`gemeinsam/`](src/main/kotlin/de/tiregelwerk/sync/gemeinsam/README.md).

| # | Schritt | Wer | Aufgabe | Eingabe | Ergebnis |
|---|---|---|---|---|---|
| – | [`klaeren`](src/main/kotlin/de/tiregelwerk/sync/klaeren/README.md) | Skill `spec-sync-klaeren`, Werkzeug `find` | macht aus einem vagen oder falschen Satz den fertigen Auftrag mit Modus, Kennungen, Bereich, Stichworten und Dokumentnamen: vergleicht ihn mit `data/` und fragt gezielt nach, oder gibt nur eine Auskunft; auf dem Schnellpfad (nur Modus und bekannte Kennungen) ohne Rückfrage | Satz des Nutzers, `data/` | `runs/auftrag-entwurf.yaml` oder Auskunft ohne Lauf |
| – | [`prepare`](src/main/kotlin/de/tiregelwerk/sync/vorbereitung/README.md), `preflight` | Werkzeug | bereiten die Arbeitsumgebung für alle Schritte vor: Lauf-ID und eigener Worktree; prüfen, dass Pipeline und Daten dem Stand von `origin/main` entsprechen und die Hook-Sperren der Agents wirken; prüfen den Auftrag gegen `data/` | `runs/auftrag-entwurf.yaml` | Lauf-ID, Worktree, `state.json`, `auftrag.yaml` |
| 1 | [`discover`](src/main/kotlin/de/tiregelwerk/sync/discover/README.md) | Werkzeug, Hauptsitzung, `lueckenpruefer` | Nur Modus `neu`: Katalog bauen, Dokumente wählen oder begründet ausschließen, Lücken prüfen | `auftrag.yaml`, `rules/discover.yaml` | `catalog.yaml`, `selection.yaml`, `selection-review.yaml` |
| 2 | [`scope`](src/main/kotlin/de/tiregelwerk/sync/scope/README.md) | Werkzeug | betroffene Quellen und Einträge bestimmen | `auftrag.yaml`, `selection.yaml`, `data/` | `scope.yaml` |
| 3 | [`sources-check`](src/main/kotlin/de/tiregelwerk/sync/sourcescheck/README.md) | Werkzeug | abrufen, Version auflösen, Hash vergleichen | `scope.yaml` | `sources.yaml` |
| 4 | [`sections`](src/main/kotlin/de/tiregelwerk/sync/sections/README.md) | Werkzeug | neue und geänderte Dokumente (bei `korrektur` auch unveränderte) in Abschnitte und Anforderungen zerlegen | `sources.yaml`, `scope.yaml` | `text/<quelle>/` |
| 5 | [`extract`](src/main/kotlin/de/tiregelwerk/sync/extract/README.md) | `extractor`, Werkzeug `coverage` | Fakt-Kandidaten mit Prüfzitat, Abdeckung messen | `text/`, ein Arbeitspaket | `candidates.yaml`, `coverage.yaml`, `coverage-result.yaml` |
| 6 | [`verify`](src/main/kotlin/de/tiregelwerk/sync/verify/README.md) | Werkzeug `locate`, `gegenpruefer` | Zitat finden, unabhängig widersprechen | `candidates.yaml`, `text/` | `located.yaml`, `verified.yaml` |
| 7 | [`propose`](src/main/kotlin/de/tiregelwerk/sync/propose/README.md) | Werkzeug `assign-ids`, `bearbeiter` | IDs vergeben, Belegtes einarbeiten | `candidates.yaml`, `verified.yaml`, `located.yaml`, `text/`, `auftrag.yaml`, `sources.yaml`, `scope.yaml`, `data/` | `fact-ids.yaml`, `data/`, `proposal.md` |
| 8 | [`validate`](src/main/kotlin/de/tiregelwerk/sync/validate/README.md) | Hauptsitzung | `./gradlew check` und Validator | `data/` | Meldungen |
| 9 | [`pr`](src/main/kotlin/de/tiregelwerk/sync/pr/README.md) | Werkzeug | Branch und Pull Request mit Prüfbericht | `data/`, `proposal.md`, Ergebnisse des Laufs | PR, `pruefbericht.md` |
| 10 | [`review`](src/main/kotlin/de/tiregelwerk/sync/review/README.md) | `pruefer` | eine Review-Runde gegen `rules/daten.md` | PR | `review/<pr>.yaml` (nur lokal) |
| 11 | [`fix`](src/main/kotlin/de/tiregelwerk/sync/fix/README.md) | `bearbeiter` | alle Befunde beheben | PR, `review/<pr>.yaml` | berichtigte `data/`, `status` und `nachweis` in `review/<pr>.yaml` |
| 12 | [`abnahme`](src/main/kotlin/de/tiregelwerk/sync/abnahme/README.md) | `abnahme` | feste Checkliste `rules/abnahme.md` | PR, `review/<pr>.yaml` | abgenommen oder abgelehnt mit Punkten |

## Beispiel: eGK aufnehmen

Veranschaulichung, kein echter Lauf.

1. `/spec-sync neu eGK --stop-after verify`
2. `klaeren` vergleicht den Satz mit `data/` und schreibt den Auftrag: Modus `neu`, Bereich und Stichworte wie `eGK`, `elektronische Gesundheitskarte`. Du bestätigst ihn. Auf dem Schnellpfad (Modus und bekannte Kennungen) fragt `klaeren` nicht.
3. `prepare` legt Lauf-ID und Worktree an, `preflight` prüft die Startbedingungen, und der Auftrag wird gegen `data/` geprüft.
4. `discover` sucht mit dem Auftrag passende Dokumente; gewählt wird jedes aktuelle, relevante davon.
5. `scope`, `sources-check` und `sections` laden sie in fester Version und zerlegen sie in Abschnitte.
6. `extract` schreibt Kandidaten mit Prüfzitat, `verify` prüft sie.
7. Der Lauf endet, `data/` bleibt unverändert. Unter `runs/<id>/` stehen Kandidaten und Urteile zur Ansicht.

## Einen Schritt allein prüfen

Du musst nicht jedes Mal die ganze Pipeline starten. Je nachdem, was du prüfen willst, gibt es einen kürzeren Weg.

| Was | Befehl | Was dabei passiert |
|---|---|---|
| Nur die Klärung eines vagen Satzes | `/spec-sync --stop-after klaeren <Satz>` | Kein Lauf und kein Worktree, am Ende steht `runs/auftrag-entwurf.yaml` |
| Nur die Belege zu einem Satz | `./gradlew -q :tooling:sync:run --args="find --text '<Satz>'"` | YAML aus `data/`, ohne LLM |
| Die Pipeline bis zu einem Schritt | `/spec-sync <Auftrag> --stop-after <schritt>` | Echter Lauf, der danach anhält, `data/` bleibt unverändert |
| Alle Schritte ohne Netz und LLM | `dry-run --run <id> --fixtures <verzeichnis> --root <repo> --stop-after <schritt>` | Feste Dateien statt LLM, siehe `src/test/resources/dryrun` |

Alles Genauere steht in der README des jeweiligen Schritts. Die der Klärung beschreibt unter „Allein ausprobieren“ drei Wege mit Beispielen.
