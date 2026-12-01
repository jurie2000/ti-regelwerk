# ti-regelwerk

Die Telematikinfrastruktur (TI) als **belegtes, versioniertes Regelwerk**.
Jede Aussage führt auf eine gematik-Quelle mit Version und Abrufdatum zurück.
Das Repo ist nur Informationsquelle: Darstellung und Vereinfachung übernehmen
andere Projekte (z. B. der TI Visualizer), die eine feste Version einbinden.

**Stand (Dezember 2026):** Gerüst, Pflege-Pipeline und Review-Ablauf sind
gebaut. `data/` enthält noch keine Fachinhalte, nur `meta.yaml`. Der erste
echte Lauf („Kartenterminal und Konnektor“) liegt als PR #24 vor und ist durch
die Verbesserungen danach überholt. Die Pipeline läuft **lokal in Claude
Code**, nicht im CI.

Inhalt: [Überblick](#überblick-in-einem-bild) ·
[Datenmodell](#das-datenmodell-die-belegkette) ·
[Aufbau](#aufbau-des-repos) · [Pflege-Lauf](#pflege-lauf-spec-sync) ·
[Review](#review-und-abnahme-je-pr) · [Workflows](#github-workflows) ·
[Nutzung](#nutzung-pages-mcp-server-skill) · [Befehle](#befehle) ·
[Offen](#offene-punkte) · [Lizenzen](#lizenzen)

## Überblick in einem Bild

```
gematik-Dokumente                     ti-regelwerk                          Nutzer
──────────────────   /spec-sync    ┌──────────────────┐  Merge   ┌────────────────────┐
gemspec, Fachportal ─────────────► │ PR mit Änderung  │ ───────► │ data/ auf main     │
(nur diese Domains)  Werkzeuge +   │ an data/ und     │ (Justin) └─────────┬──────────┘
                     Agents        │ Prüfbericht      │                    │ publish.yml
                                   └────────┬─────────┘                    ▼
                                            │ review-ablauf     GitHub Pages je Version:
                                            ▼                   ti.sqlite, JSON-API,
                                   Gates → Review → Fix →       changes.json, llms.txt
                                   Nachprüfung → Abnahme                   │
                                                                           ▼
                                                              MCP-Server, Visualizer, …
```

Drei Grundsätze tragen alles:

1. **Belegt oder `offen`.** Jede Aussage hängt an einem Fakt, jeder Fakt an
   einer Quelle mit aufgelöster Version. Was nicht belegt ist, heißt `offen`.
2. **Was sich programmieren lässt, wird programmiert.** Abrufen, Zerlegen,
   Zitate finden, IDs vergeben, Status schreiben und Prüfen machen
   Kotlin-Werkzeuge. Ein LLM arbeitet nur, wo Text verstanden oder
   formuliert werden muss.
3. **Der Mensch entscheidet.** Jeder Lauf endet als Pull Request. Gemergt
   wird nur durch Justin.

## Das Datenmodell: die Belegkette

```
Modell-Eintrag ──basedOn──► Fakt ──source──► Quelle
(Komponente, Verbindung,    (eine Aussage,    (gematik-Dokument mit
 Ablauf, Regel)              eigene Worte,     Version, Abrufdatum,
                             Fundstelle)       Hash, Fristen)
```

- **Quellen** (`data/sources/<id>.yaml`) sind gematik-Dokumente mit
  aufgelöster Version, nie `latest`. Jede Quelle hat ein festes, eindeutiges
  Fakten-Kürzel (`factPrefix`), das sich nie ändert.
- **Fakten** (`data/facts/<quelle>.yaml`) sind einzelne, ohne Kontext
  verständliche Aussagen in eigenen Worten, mit Abschnitt und genauer
  Fundstelle (`locator`: Seite, Anker, Anforderungs-ID, Schlüsselwort, Link).
  Fakt-IDs vergibt ein Werkzeug (`assign-ids`), nicht das LLM.
- **Modell** (`data/model/`) ist das, was Konsumenten nutzen: Komponenten,
  erlaubte Verbindungen, Abläufe mit Schritten und Regeln. Jeder Eintrag und
  jeder Ablaufschritt nennt in `basedOn` die Fakten, auf denen er beruht.
- **Status:** `bestätigt` (ein Fakt trägt die Aussage direkt), `plausibel`
  (abgeleitet, nicht direkt belegt), `offen`, `entfallen`.
- **Zeit:** Jeder Eintrag gilt von `validFrom` bis `validUntil`.
- **Änderungsarten** (genau eine je PR, `revision` +1, `lastChange` mit `note`):
  - `spec`: die TI hat sich geändert. Der alte Stand wandert nach `previous:`
    in derselben Datei, die ID bleibt.
  - `korrektur`: wir hatten es falsch. Direkt berichtigen, Gültigkeit bleibt.
    Danach alle Einträge prüfen, die den Fakt in `basedOn` haben.
- **Archiv:** Nichts wird gelöscht. Nach 24 Monaten (`archiveAfterMonths` in
  `data/meta.yaml`) wandern abgelaufene Stände per Befehl nach `archive/`.

Wie ein Eintrag genau aussieht (Reihenfolge der Felder, Textformeln, Namen,
Vokabular), regelt `rules/daten.md` mit Mustereinträgen in `rules/referenz/`
und den Begriffen in `rules/vocabulary.yaml`. Ziel: Ein Eintrag zum
Kartenterminal sieht genauso aus wie einer zum E-Rezept-Fachdienst.

## Aufbau des Repos

```
data/                 Quelle der Wahrheit (YAML): meta, sources, facts, model/
archive/              Entfallenes, gleiche Struktur wie data/ (nur bei alten Stichtagen lesen)
schema/               JSON Schemas je Eintragsart, Vertrag nach außen (+ review.json)
rules/                Datenvertrag, Review- und Abnahmeregeln, discover-Einstiegsseiten
playbooks/            spec-sync.yaml: Schritte, Haltepunkte, Format von runs/latest.json
tooling/
  model/              Datenklassen, YAML laden
  validate/           Validator mit Datenlint und PR-Modus, Befehl archive
  build/              erzeugt site/ (SQLite, JSON-API, changes.json, llms.txt)
  mcp/                stdio-MCP-Server für Agents, die die Daten nutzen
  sync/               Werkzeuge des Pflege-Laufs (discover, sources-check, sections, …)
  gates/              Gates für Code-PRs: Abdeckung geänderter Code, Benchmark
.claude/
  commands/           /spec-sync (Pflege-Lauf), /pr-review (Code-Review)
  skills/             spec-sync-*, review-ablauf, pr-review und Fach-Reviews
  agents/             extractor, gegenpruefer, bearbeiter, pruefer, nachpruefer, abnahme, Fach-Reviewer
  hooks/agent-guard.py  begrenzt, was jeder Agent ausführen darf
consumer/skills/      Skill ti-verstehen für Agents, die das Regelwerk nutzen
docs/                 Konzepte: 000 Grundgerüst, 001 Pflege, 002 Review (Entscheidungen, Tasks, Erkenntnisse)
.github/workflows/    validate, publish, spec-sync
CLAUDE.md             verbindliche Regeln für KI-Agenten in diesem Repo
```

Nicht eingecheckt: `site/` (Build-Ausgabe), `runs/` (Zwischenstände der
Läufe), `*.sqlite`. Die Befundliste `review/<pr>.yaml` liegt nur während des
Reviews im PR-Branch und wird nach der Abnahme entfernt.

## Pflege-Lauf (spec-sync)

Neue oder geänderte Inhalte in `data/` kommen nur über einen Lauf des
Playbooks `playbooks/spec-sync.yaml`. Der Lauf hat genau einen **Modus**:

| Modus | Wann | Ergebnis in `data/` |
|---|---|---|
| `neu` | ein Bereich der TI wird aufgenommen | neue Quellen, Fakten, Modell-Einträge |
| `spec` | eine Quelle hat eine neue Version | alter Stand nach `previous:`, IDs bleiben |
| `korrektur` | wir hatten etwas falsch | direkt berichtigt, Gültigkeit bleibt |

### Starten

In Claude Code im Repo:

```
/spec-sync Kartenterminal und Konnektor aufnehmen
/spec-sync gemSpec_KT auf neue Version prüfen --stop-after pr
/spec-sync --stop-after abnahme
```

- Leerer Auftrag = alle Quellen auf neue Versionen prüfen.
- Ohne `--stop-after` hält der Lauf nach `verify` an (Standard für die ersten
  Läufe). `--stop-after pr` geht bis zum PR, `--stop-after abnahme` durch den
  ganzen Review-Ablauf.
- Der Lauf arbeitet in einem eigenen Worktree
  (`../ti-regelwerk-sync-<lauf-id>`), `main` bleibt unberührt.
- Üben ohne Netz und ohne LLM:
  `./gradlew -q :tooling:sync:run --args="dry-run --fixtures tooling/sync/src/test/resources/dryrun --root ."`

### Schritte

```mermaid
flowchart TD
    A([Auftrag]) --> T[triage<br/>Modus, Bereich, Stichworte]
    T --> D[discover<br/>Katalog aus gematik-Seiten, Auswahl]
    D --> S[scope<br/>betroffene Quellen und IDs]
    S --> C[sources-check<br/>Abruf, Version, Hash]
    C --> X[sections<br/>Abschnitte, Anforderungs-IDs]
    X --> E[extract<br/>Fakt-Kandidaten mit Prüfzitat]
    E --> CV[coverage<br/>jede Anforderung aufgenommen oder verworfen]
    CV --> L[locate<br/>Zitat finden, Fundstelle, Link]
    L --> V[verify<br/>unabhängige Gegenprüfung]
    V --> I[assign-ids<br/>stabile Fakt-IDs]
    I --> P[propose<br/>Entwurf in data/, proposal.md]
    P --> VA[validate<br/>gradlew check, Validator]
    VA -- rot, einmal --> P
    VA --> PR[pr<br/>Branch, PR, Prüfbericht]
    PR --> RV[review<br/>Gates, Agent pruefer]
    RV --> F[fix<br/>alle Befunde]
    F --> N[nachpruefung]
    N -- nicht umgesetzt --> F
    N --> AB[abnahme<br/>feste Checkliste]
    AB -- abgelehnt --> F
    AB --> J([Justin: Prüfbericht abhaken, mergen])
    J --> PUB[publish<br/>GitHub Pages]

    classDef tool fill:#E1F5EE,stroke:#0F6E56,color:#085041
    classDef agent fill:#EEEDFE,stroke:#534AB7,color:#3C3489
    classDef human fill:#FAECE7,stroke:#993C1D,color:#712B13
    class D,S,C,X,CV,L,I,VA,PR,PUB tool
    class T,E,V,P,RV,F,N,AB agent
    class A,J human
```

Grün = Kotlin-Werkzeug (`tooling/sync`, ohne LLM), lila = LLM (Skill in der
Hauptsitzung oder Subagent), orange = Mensch.

| Schritt | Wer (Modell) | Was passiert | Ausgabe in `runs/<id>/` |
|---|---|---|---|
| `triage` | Skill `spec-sync-triage` | Auftrag in Modus, Bereich und Stichworte übersetzen | `triage.yaml` |
| `discover` | Werkzeug + Skill `spec-sync-triage` | Katalog aus festen gematik-Einstiegsseiten (`rules/discover.yaml`) bauen; das LLM wählt nur daraus | `catalog.yaml`, `selection.yaml` |
| `scope` | Werkzeug | Quellen und Einträge finden, die über `basedOn` betroffen sind | `scope.yaml` |
| `sources-check` | Werkzeug | abrufen (Allowlist: nur gematik-Domains), Version auflösen, Hash vergleichen | `sources.yaml` |
| `sections` | Werkzeug | HTML/PDF in Abschnitte zerlegen, Anforderungs-IDs je Abschnitt | `text/<quelle>/…`, `toc.yaml`, `requirements.yaml` |
| `extract` | Agent `extractor` (Sonnet), danach Werkzeug `coverage` | gewählte Abschnitte lesen, Fakt-Kandidaten mit kurzem Prüfzitat; jede Anforderung aufgenommen oder mit Grund verworfen | `candidates.yaml`, `coverage.yaml` |
| `verify` | Werkzeug `locate`, dann Agent `gegenpruefer` (Opus) | Zitat an der Fundstelle finden, `confidence` ableiten, Link bauen; unabhängig gegenprüfen, Ausnahmen suchen, Gegenfragen stellen | `located.yaml`, `verified.yaml` |
| `propose` | Werkzeug `assign-ids`, dann Agent `bearbeiter` (Opus) | IDs vergeben; belegte Kandidaten mit `data/` abgleichen und als Entwurf einarbeiten | `fact-ids.yaml`, `proposal.md`, Änderungen in `data/` |
| `validate` | Werkzeug | `./gradlew check` und Validator; rot → `bearbeiter` bessert einmal nach | |
| `pr` | Werkzeug | Branch `sync/<modus>-<datum>-<kurzname>`, PR mit Label = Modus und Prüfbericht | `pruefbericht.md` |
| `review` … `abnahme` | Skill `review-ablauf` | siehe [Review und Abnahme](#review-und-abnahme-je-pr) | `review/<pr>.yaml` im PR-Branch |

**Warum diese Modelle:** Sonnet, wo viel gelesen oder nach klarer Liste
geprüft wird (`triage`, `extract`, `nachpruefer`). Opus, wo geurteilt wird
(`gegenpruefer`, `bearbeiter`, `pruefer`, `abnahme`). Der `gegenpruefer`
nutzt bewusst ein anderes Modell als der `extractor`, damit beide nicht
dieselben Fehler machen, und bekommt nur `id`, `source`, `section`, `quote`,
`statement` und die Fundstelle, nie die Einschätzung des `extractor`.

### Status, Haltepunkte, Klärungsrunde

- **Status:** Jeder Schritt meldet `running`, dann `done`, `skipped`,
  `failed` oder `waiting_for_human` über das Werkzeug `run-state`. Es schreibt
  `runs/<id>/state.json` und `runs/latest.json`. Das LLM schreibt nie selbst
  Status-JSON und ruft nie selbst URLs ab.
- **Haltepunkte** stehen je Schritt im Playbook, z. B.: Modus unklar, kein
  passendes Dokument im Katalog, mehr als 15 passende Abschnitte je Quelle,
  `coverage` findet offene Anforderungen, Gegenprüfung `widersprüchlich`.
  Dann `waiting_for_human` mit knapper Frage.
- **Abbruch ohne PR:** Modus `spec` und alle Quellen unverändert, keine
  betroffene Quelle, keine Kandidaten oder keine Abweichung vom Bestand.
- **Klärungsrunde:** Offene Fragen nach `verify` und `propose` gehen nicht
  ungeprüft an den Menschen. Ist eine aus den gelesenen Abschnitten
  beantwortbar, bekommt der Agent sie einmal zurück. Was bleibt, ist eine
  `entscheidung` oder `quelle_fehlt` und steht im PR.
- **Grenzen:** höchstens 3 Quellen je Lauf; Agents lesen nur gewählte
  Abschnitte. Prüfzitate (≤ 15 Wörter) stehen nur in `runs/` und im PR,
  nie in `data/`.

### Prüfbericht

Der PR eines Laufs enthält einen Prüfbericht: je Fakt Aussage, Prüfzitat,
Urteil der Gegenprüfung und ein Link direkt auf die Fundstelle
(`…#A_12345` bzw. `….pdf#page=42`), dazu die Abdeckung der Anforderungen und
die offenen Punkte. Damit lässt sich die menschliche Abnahme in Minuten
statt Stunden erledigen.

## Review und Abnahme je PR

Jeder PR, ob Daten oder Code, läuft durch denselben Ablauf (Skill
`review-ablauf`, Konzept `docs/002-review.md`):

```
Gates (Maschine) ─► Review, genau 1 Runde ─► Fix aller Befunde ─► Nachprüfung ─► Abnahme ─► Merge durch Justin
   rot: zurück,                               behoben oder          keine neuen     feste
   zählt nicht                                widerlegt mit Beleg   Befunde         Checkliste
```

| | Daten-PR (`data/`, `archive/`) | Code-PR (alles andere) |
|---|---|---|
| Art | `neu`, `spec`, `korrektur`, `archiv` | `tooling` oder `regeln` (`rules/`, Freigabe Justin) |
| Gates | Validator mit PR-Modus und Datenlint | `./gradlew check`, Abdeckung geänderter Code ≥ 80 %, Benchmark ≤ 20 % langsamer, Validator |
| Review | Agent `pruefer` gegen `rules/daten.md` | `/pr-review` mit Fach-Agents (Clean Code, Tests, Sicherheit, Architektur, Performance, Observability), Merge-Kriterien `rules/review-code.md` |
| Fix | Agent `bearbeiter` | Hauptsitzung |
| Nachprüfung | Agent `nachpruefer`: ist jeder Befund laut Diff umgesetzt, nichts außerhalb geändert? | gleich |
| Abnahme | Agent `abnahme` mit `rules/abnahme.md` | gleich |

Regeln dabei:

- **Alle Befunde werden behoben.** Die Schwere bestimmt nur die
  Reihenfolge. Einzige Ausnahme: ein Befund ist nachweislich falsch
  (`widerlegt` mit Regel, Test oder Messung).
- Die Befunde stehen in `review/<pr>.yaml` (Format `schema/review.json`).
  Nach dem Review ändern sich dort nur `status` und `nachweis`. Nach der
  Abnahme wird die Datei in einem eigenen Commit entfernt.
- Der PR-Text zeigt die Befunde als Tabelle „Befund · Schwere · Status ·
  Nachweis“.
- Abgelehnt → nur die genannten Punkte beheben, erneut Abnahme. Nach der
  zweiten Ablehnung entscheidet Justin.
- Daten und Code nie im selben PR, `spec` und `korrektur` nie im selben PR.
- Die Fach-Agents arbeiten nur lesend; was sie ausführen dürfen, begrenzt
  der Hook `.claude/hooks/agent-guard.py` (Details in `CLAUDE.md`).

## GitHub-Workflows

| Workflow | Auslöser | Was er tut |
|---|---|---|
| `validate.yml` | jeder PR gegen `main` | `./gradlew check`, Abdeckung, Benchmark main gegen PR, Validator im PR-Modus |
| `publish.yml` | Push auf `main`, Tag `v*`, Ende von `spec-sync` | baut `site/` (alle bisherigen Versionen + neue), deployt auf Pages; bei Tag hängt er das MCP-JAR an das Release |
| `spec-sync.yml` | montags 05:00 UTC, monatlich, manuell | **noch ohne KI-Lauf**: nur Validator und `runs/latest.json`; monatlich der Archiv-Job, der bei Treffern einen PR mit Label `archiv` öffnet |

Der KI-Lauf im CI ist Phase 3 und noch nicht gebaut.

## Nutzung: Pages, MCP-Server, Skill

Der Build veröffentlicht je Version eine statische API auf GitHub Pages:
`v/<version>/ti.sqlite`, `index.json`, `api/…`, `changes.json`, `llms.txt`,
dazu `versions.json` und `runs/latest.json` (Stand des letzten Laufs). Die
Version steht in `data/meta.yaml` (z. B. `2026.12.0`).

### MCP-Server

Das JAR `ti-regelwerk-mcp.jar` hängt an den GitHub Releases (Tag `v*`). Bis
zum ersten Release baut `./gradlew :tooling:mcp:shadowJar` es lokal nach
`tooling/mcp/build/libs/ti-regelwerk-mcp.jar`. Einbindung in Claude Code:

```
claude mcp add ti-regelwerk -- java -jar /pfad/zu/ti-regelwerk-mcp.jar
```

Oder als `.mcp.json` im Projekt:

```json
{
  "mcpServers": {
    "ti-regelwerk": {
      "command": "java",
      "args": ["-jar", "/pfad/zu/ti-regelwerk-mcp.jar"]
    }
  }
}
```

Optionen (an `args` anhängen): `--data <pfad/ti.sqlite>` liest lokal statt von
Pages, `--version <v>` wählt eine Version (sonst die neueste), `--base-url <url>`
ersetzt die Pages-Adresse (auch `TI_REGELWERK_BASE_URL`). Heruntergeladene
Daten liegen in `~/.cache/ti-regelwerk` (`TI_REGELWERK_CACHE` ändert das).

Tools: `search` (ID finden), `get` (Eintrag, mit `include` auch Fakten,
Quellen, Historie), `get_flow` (Ablauf mit Schritten), `neighbors`
(Verbindungen und Regeln einer Komponente), `changes_since` (Änderungen seit
einer Version).

### Skill für Nutzer

Der Skill [`consumer/skills/ti-verstehen/SKILL.md`](consumer/skills/ti-verstehen/SKILL.md)
erklärt einem Agenten, wann er welches Tool nutzt und wie er belegt antwortet.
Einbinden: den Ordner `consumer/skills/ti-verstehen` nach `.claude/skills/`
kopieren (Projekt) oder nach `~/.claude/skills/` (alle Projekte).

## Befehle

Voraussetzung: JDK 21.

| Zweck | Befehl |
|---|---|
| alle Prüfungen (Tests, Lint) | `./gradlew check` |
| Validator auf `data/` | `./gradlew :tooling:validate:run` |
| Validator im PR-Modus | `./gradlew :tooling:validate:run --args=". --base origin/main"` |
| Abdeckung geänderter Code | `./gradlew check koverXmlReport :tooling:gates:coverage -Pbase=origin/main` |
| Site bauen | `./gradlew :tooling:build:run` |
| MCP-JAR bauen | `./gradlew :tooling:mcp:shadowJar` |
| Archivieren (Probe / echt) | `./gradlew :tooling:validate:archive --dry` / ohne `--dry`, Stichtag mit `--today <JJJJ-MM-TT>` |
| Pflege-Lauf | `/spec-sync <Auftrag> [--stop-after <schritt>]` in Claude Code |
| Werkzeug einzeln | `./gradlew -q :tooling:sync:run --args="<befehl> --run <id>"` |
| Code-Review | `/pr-review` in Claude Code |

Beim Archivieren: `--dry-run` fängt Gradle selbst ab und führt nichts aus,
daher `--dry`. Die Dateien werden neu serialisiert, Kommentare gehen verloren.

## Wo steht was

| Frage | Datei |
|---|---|
| Was dürfen Agents, was nicht? | `CLAUDE.md` |
| Wie sieht ein Eintrag aus? | `rules/daten.md`, `rules/referenz/`, `rules/vocabulary.yaml` |
| Wann ist ein Code-PR mergebar? | `rules/review-code.md` |
| Was prüft die Abnahme? | `rules/abnahme.md` |
| Welche Schritte hat ein Lauf, wann hält er an? | `playbooks/spec-sync.yaml`, `.claude/commands/spec-sync.md` |
| Warum ist es so gebaut? | `docs/000-grundgeruest.md`, `docs/001-pflege.md`, `docs/002-review.md` |
| Was hat der erste Lauf gezeigt? | `docs/001-pflege.md`, Abschnitt 13 |

Die Konzepte in `docs/` sind Entwurfs- und Entscheidungsstand mit Tasks.
Diese README beschreibt den aktuellen Stand.

## Offene Punkte

- **Erster Inhalt:** `data/` ist leer. PR #24 (erster Lauf) ist überholt;
  ein neuer Lauf mit allen Verbesserungen (P-012 bis P-016) steht aus und
  zeigt, ob die Läufe jetzt gleicher werden.
- **Fachfragen:** K-011 (gilt das Löschen der Pairing-Informationen nur über
  den Administrator auch beim Werksreset?), K-023 (welche Fassung von
  TIP1-A_4538 gilt wann?), D13 (Konnektor und TI-Gateway, braucht einen Lauf
  mit `gemSpec_TI-Gateway`).
- **Datenmodell-Lücken:** Rollen, „Teil von“, `protocol` als Liste,
  Zustände, Produkttypversion. Jeweils eigener PR mit Beleg.
- **Validator:** prüft noch nicht, dass ein alter Fakt bei `spec` auf
  `entfallen` gesetzt wird.
- **Phase 3:** KI-Lauf im CI (`spec-sync.yml`).

## Lizenzen

Code: MIT (`LICENSE`). Daten in `data/`: CC BY 4.0 (`data/LICENSE`). Wer die
Daten nutzt, nennt dabei „ti-regelwerk“ und die verwendete Version
(z. B. `2026.12.0`).
