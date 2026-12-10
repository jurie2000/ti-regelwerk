# 2 fetch

Dieser Schritt klärt, was der Lauf überhaupt anfasst, und holt dann die Dokumente. Zuerst sucht er in `data/` alle
Einträge, die zum Auftrag passen, und alle, die auf deren Fakten aufbauen. Danach lädt er die betroffenen Dokumente von
den erlaubten gematik-Seiten, löst die genaue Version auf und vergleicht den Hash mit dem bisher bekannten Stand. So steht
fest, welche Dokumente neu oder geändert sind. Das erledigt ein Script, kein LLM.

**Eingabe:** `auftrag.yaml`, `selection.yaml`, `data/`
**Ausgabe:** `scope.yaml`, `sources.yaml`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Script `fetch` (`umsetzung/Fetch.kt`) führt nacheinander zwei Bausteine aus:

1. `scope` ([`../scope/umsetzung/Scope.kt`](../scope/umsetzung/Scope.kt)): Treffer in `data/`, alle Einträge, die über `basedOn` daran hängen, bei `neu` die gewählten Dokumente. Ergebnis: `scope.yaml`.
2. `sources-check` ([`../sourcescheck/umsetzung/SourcesCheck.kt`](../sourcescheck/umsetzung/SourcesCheck.kt)): abrufen, Version auflösen, Hash vergleichen. Ergebnis: `sources.yaml` und die geladenen Quellen unter `raw/` (für `sections`). Ohne betroffene Quelle entfällt dieser Teil.

Der Befehl `scope` läuft zusätzlich allein: `propose` führt ihn nach dem Nachziehen von `origin/main` erneut aus, um zu sehen, ob sich `scope.yaml` ändert. Das braucht keinen Abruf.

## Prüfung

Vorher läuft die Prüfung von `selection.yaml`, falls vorhanden. Den Auftrag hat `prepare` schon geprüft. Neue URLs müssen im Katalog (oder wörtlich im Auftrag) stehen und auf einem erlaubten Host liegen. Abgerufen wird nur von erlaubten Hosts, auch bei Weiterleitungen.

Ist keine Quelle betroffen, hält der Lauf bei `korrektur` und bei `spec` an. Bei `spec` fragt er, ob `neu` gemeint ist.

## Wer liest das Ergebnis

`sections`, `locate`, `propose`, `pr`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
