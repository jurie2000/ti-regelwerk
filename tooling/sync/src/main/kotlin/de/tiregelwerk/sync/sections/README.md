# 3 sections

Zerlegt die Dokumente in Abschnitte und Anforderungen.

**Eingabe:** `sources.yaml`, `scope.yaml` (Modus), `raw/` (von `fetch` geladene Quellen)
**Ausgabe:** `text/<quelle>/` mit `toc.yaml`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Zerlegt werden neue und geänderte Quellen, bei `korrektur` auch unveränderte. Script `sections` (`umsetzung/Sections.kt`, `DocMeta.kt`, `Requirements.kt`).

- Zerlegt wird die Datei aus `raw/<quelle>.html|pdf`, die `sources-check` geladen hat. Ihr Hash muss zu `sources.yaml` passen, sonst bricht der Schritt ab. Nur wenn `raw/` fehlt (früherer Lauf), wird die Quelle erneut abgerufen.
- Verzeichnisse ohne Anforderung (Abbildungs-, Tabellenverzeichnis, Referenzierte Dokumente, Literatur, Dokumentenhistorie) bekommen in `toc.yaml` `skip` mit Grund und liegen in keinem Arbeitspaket. Der Prüfbericht nennt sie. Glossar und Abkürzungen bleiben.

## Prüfung

Kein eigener Prüfschritt.

## Wer liest das Ergebnis

`extract`, `verify`, `propose`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
