# 3 sections

Dieser Schritt macht aus den geladenen Dokumenten (HTML oder PDF) handliche Teile. Ein Script schneidet sie in
Abschnitte nach den Überschriften und erkennt darin jede Anforderung an ihrer Kopfzeile (ID und Titel). Jeder Abschnitt wird
eine eigene Textdatei, dazu kommen ein Inhaltsverzeichnis und eine Liste aller Anforderungen. Die späteren Schritte lesen nur
noch diese Teile und nie ein ganzes Dokument.

**Eingabe:** `sources.yaml`, `scope.yaml` (Modus), `raw/` (von `fetch` geladene Quellen)
**Ausgabe:** `text/<quelle>/` mit `toc.yaml`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

Zerlegt werden neue und geänderte Quellen, bei `korrektur` auch unveränderte. Script `sections` (`umsetzung/Sections.kt`, `DocMeta.kt`, `Requirements.kt`).

- Zerlegt wird die Datei aus `raw/<quelle>.html|pdf`, die `sources-check` geladen hat. Ihr Hash muss zu `sources.yaml` passen, sonst bricht der Schritt ab (ein Lauf, dessen `sources.yaml` mit einem älteren Hash-Verfahren entstand, beginnt mit `sources-check` neu). Nur wenn `raw/` fehlt (früherer Lauf), wird die Quelle erneut abgerufen.
- Verzeichnisse ohne Anforderung (Abbildungs-, Tabellenverzeichnis, Referenzierte Dokumente, Literatur, Dokumentenhistorie) bekommen in `toc.yaml` `skip` mit Grund und liegen in keinem Arbeitspaket. Der Prüfbericht nennt sie. Glossar und Abkürzungen bleiben.

## Prüfung

Kein eigener Prüfschritt.

## Wer liest das Ergebnis

`extract`, `verify`, `propose`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
