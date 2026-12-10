# 3 sections

Zerlegt die Dokumente in Abschnitte und Anforderungen.

**Eingabe:** `sources.yaml`, `scope.yaml` (Modus), `raw/` (von `fetch` geladene Quellen)
**Ausgabe:** `text/<quelle>/` mit `toc.yaml`, `requirements.yaml`, `meta.yaml` und je Abschnitt einer `<nummer>.txt`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Beispiele

Auszüge aus einem echten Lauf (`gemSpec_Kon` 5.28.0, Modus `neu`).

**Eingabe `scope.yaml`** (nur `mode` wird gelesen):

```yaml
mode: neu
sources:
- id: gemSpec_Kon
  url: https://gemspec.gematik.de/docs/gemSpec/gemSpec_Kon/gemSpec_Kon_V5.28.0/
newSources:
- gemSpec_Kon
```

**Eingabe `sources.yaml`** (von `fetch`; `sha256` muss zur Datei in `raw/` passen):

```yaml
sources:
- id: gemSpec_Kon
  url: https://gemspec.gematik.de/docs/gemSpec/gemSpec_Kon/gemSpec_Kon_V5.28.0/
  resolvedUrl: https://gemspec.gematik.de/docs/gemSpec/gemSpec_Kon/gemSpec_Kon_V5.28.0/
  newVersion: 5.28.0
  sha256: 9f0b571d07b1cb94e2e93940220e4f130888294b5d56f934a9d2ad0d60fa0038
  retrieved: 2026-12-02
  status: neu
```

**Ausgabe `text/gemSpec_Kon/toc.yaml`** (`requirements` nur bei > 0, `skip` nur bei übersprungenen Verzeichnissen, dann mit dem Grund `Verzeichnis ohne Anforderungen`):

```yaml
source: gemSpec_Kon
version: 5.28.0
sections:
- number: "1.1"
  title: Zielsetzung
  chars: 1505
  file: 1.1.txt
  anchor: "1.1"
- number: 3.1.1
  title: Dokumentformate
  chars: 3333
  file: 3.1.1.txt
  anchor: 3.1.1
  requirements: 6
```

**Ausgabe `text/gemSpec_Kon/requirements.yaml`** (`section` verweist auf `number` in `toc.yaml`):

```yaml
source: gemSpec_Kon
version: 5.28.0
requirements:
- id: TIP1-A_4500-02
  section: 3.1.1
  title: Dokumentgrößen von 25 MB
- id: A_19052-01
  section: 3.1.1
  title: Mindestanforderungen an Dokumente und Nachrichten
```

**Ausgabe `text/gemSpec_Kon/meta.yaml`** (Titel und Historie nur bei HTML-Quellen, bei PDF leer):

```yaml
source: gemSpec_Kon
version: 5.28.0
url: https://gemspec.gematik.de/docs/gemSpec/gemSpec_Kon/gemSpec_Kon_V5.28.0/
title: Spezifikation Konnektor
releaseDate: 2026-07-22
history:
- version: 5.27.0
  date: 2026-01-29
- version: 5.28.0
```

**Ausgabe `text/gemSpec_Kon/3.1.1.txt`** (Abschnittstext, Anforderungen als `<ID> - <Titel>`, Ende bei `[<=]`):

```text
TIP1-A_4500-02 - Dokumentgrößen von 25 MB
Der Konnektor MUSS für alle Außenschnittstellen, in denen ein Dokument verarbeitet wird, Dokumente mit einer Größe <= 25 MB (26.214.400 Byte) unterstützen. [...] [<=]
```

## Umsetzung

Zerlegt werden neue und geänderte Quellen, bei `korrektur` auch unveränderte. Script `sections` (`umsetzung/Sections.kt`, `DocMeta.kt`, `Requirements.kt`).

- Zerlegt wird die Datei aus `raw/<quelle>.html|pdf`, die `sources-check` geladen hat. Ihr Hash muss zu `sources.yaml` passen, sonst bricht der Schritt ab. Nur wenn `raw/` fehlt (früherer Lauf), wird die Quelle erneut abgerufen.
- Verzeichnisse ohne Anforderung (Abbildungs-, Tabellenverzeichnis, Referenzierte Dokumente, Literatur, Dokumentenhistorie) bekommen in `toc.yaml` `skip` mit Grund und liegen in keinem Arbeitspaket. Der Prüfbericht nennt sie. Glossar und Abkürzungen bleiben.

## Prüfung

Kein eigener Prüfschritt.

## Wer liest das Ergebnis

`extract`, `verify`, `propose`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
