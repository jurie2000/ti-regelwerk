# 3 sources-check

Holt die Dokumente und stellt fest, ob sie neu oder geändert sind.

**Eingabe:** `scope.yaml`
**Ausgabe:** `sources.yaml`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Script `sources-check` (`umsetzung/SourcesCheck.kt`): abrufen, Version auflösen, Hash vergleichen.

## Prüfung

Abruf nur von erlaubten Hosts, auch bei Weiterleitungen.

## Wer liest das Ergebnis

`sections`, `locate`, `propose`, `pr`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
