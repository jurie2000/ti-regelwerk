# 5 sections

Zerlegt die Dokumente in Abschnitte und Anforderungen.

**Eingabe:** `sources.yaml`
**Ausgabe:** `text/<quelle>/` mit `toc.yaml`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Script `sections` (`umsetzung/Sections.kt`, `DocMeta.kt`, `Requirements.kt`).

## Prüfung

Kein eigener Prüfschritt.

## Wer liest das Ergebnis

`extract`, `verify`, `propose`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
