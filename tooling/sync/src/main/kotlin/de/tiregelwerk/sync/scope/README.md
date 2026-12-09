# 2 scope

Bestimmt, welche Quellen und Einträge betroffen sind.

**Eingabe:** `auftrag.yaml`, `selection.yaml`, `data/`
**Ausgabe:** `scope.yaml`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Script `scope` (`umsetzung/Scope.kt`): Treffer in `data/`, alle Einträge, die über `basedOn` daran hängen, bei `neu` die gewählten Dokumente.

## Prüfung

Vorher läuft die Prüfung von `selection.yaml`, falls vorhanden. Den Auftrag hat `prepare` schon geprüft. Neue URLs müssen im Katalog (oder wörtlich im Auftrag) stehen und auf einem erlaubten Host liegen.

Ist keine Quelle betroffen, hält der Lauf bei `korrektur` und bei `spec` an. Bei `spec` fragt er, ob `neu` gemeint ist.

## Wer liest das Ergebnis

`sources-check`, `sections`, `propose`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
