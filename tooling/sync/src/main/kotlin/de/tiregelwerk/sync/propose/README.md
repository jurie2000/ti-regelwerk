# 6 propose

Dieser Schritt macht aus den geprüften Aussagen den Entwurf für `data/`. Zuerst vergibt ein Script jedem neuen Fakt
eine feste ID. Dann gleicht ein Agent die belegten Aussagen mit dem Bestand ab. Neues kommt hinzu, Geändertes wird
berichtigt, und der alte Stand wandert nach `previous`. Was er geändert hat und warum, steht in `proposal.md`. In `data/`
entsteht nur ein Entwurf, erst der Pull Request bringt ihn in den Bestand.

**Eingabe:** `candidates.yaml`, `verified.yaml`, `located.yaml`, `text/`, `auftrag.yaml`, `sources.yaml`, `scope.yaml`, `data/`
**Ausgabe:** `fact-ids.yaml`, `draft-report.yaml`, `data/`, `proposal.md`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

0. In einem Schleifenlauf führt `package-collect` vorher alle Pakete zusammen (`candidates.yaml`, `verified.yaml`, `located.yaml`, `coverage.yaml`); `assign-ids` verlangt das. Ein zweites `package-collect` rechnet den Stand neu.
1. Script `assign-ids` (`umsetzung/AssignIds.kt`): vergibt die Fakt-IDs deterministisch.
2. Script `draft-facts` (`umsetzung/DraftFacts.kt`): schreibt die mechanischen Fakten nach `data/facts/<source>.yaml`
   (`id`, `source`, `section`, `statement`, `locator`, `revision: 1`, `lastChange`; `status` nur `entfallen`) und `draft-report.yaml`
   (`written`, `retired`, `skipped`). Je Modus: `neu` schreibt `change: neu`. `spec` schreibt bei neuer Quellversion `change: neu` mit
   `lastChange.note` „Aus Version <v> übernommen.“ und bei `abweichend` den neuen Fakt (`newId`, `note` „Ersetzt <alt> in Version <v>.“); der alte Fakt bekommt
   `status: entfallen`, `revision` +1 und `lastChange` (`type: spec`, `note` „Ersetzt durch <neu> in Version <v>.“), nur wenn sein Block die Form hat, die der
   Lint verlangt, sonst bricht das Werkzeug ab. `korrektur` schreibt `change: neu` einer Quelle, die `sources.yaml` als `unverändert` führt und die in
   `scope.yaml` steht, als Lücke (Entwurf, `note` „Lücke aus unveränderter Quelle gefüllt.“). Nicht geschrieben werden `abweichend` in `korrektur`
   (Berichtigen), `gleich`, `spec` ohne neue Version, eine Aussage über 300 Zeichen, eine doppelte ID und eine ID mit anderer Aussage; sie stehen mit Grund im
   Report. Im Modus `spec` braucht das Werkzeug eine aufgelöste `newVersion` in `sources.yaml` (höchstens 40 Zeichen, nur `0-9A-Za-z._+-`); sonst überspringt es den
   Kandidaten (`Version der Quelle unklar`). Damit bleibt jede `note` unter 200 Zeichen (Schema). Der Bestand bleibt bis auf den alten Fakt unverändert;
   eine Wiederholung schreibt nichts doppelt und meldet einen schon geschriebenen Fakt mit gleicher Aussage wieder unter `written`. Alle Eingaben werden geprüft,
   bevor eine Datei entsteht; dann werden die Dateien vorbereitet und erst danach ersetzt. Das Werkzeug urteilt nicht: Aussage, `locator` und IDs kommen
   unverändert aus dem Lauf.
3. Agent `bearbeiter` (Skill `spec-sync-propose`): prüft den Rohentwurf (`written`, `retired`), schreibt die Modell-Einträge (`basedOn`, `previous`), `proposal.md` und
   das Berichtigen in `korrektur`, bearbeitet die `skipped`-Kandidaten und streicht eine Lücke, die nicht passt.
4. `check --step propose` (`pruefung/ProposeCheck.kt`): gleicht den Entwurf mit dem Lauf ab (siehe Prüfung).

## Modus korrektur: Berichtigen und Lücke füllen

Bei `korrektur` gibt es zwei Fälle. Beim Berichtigen ändert der Agent Fakten, denen die Quelle widerspricht, und die ID bleibt. Beim Füllen
einer Lücke übernimmt er einen belegten Kandidaten, der noch nicht in `data/` steht, als neuen Fakt mit der ID aus `fact-ids.yaml`. Das gilt nur für
Quellen, die `sources.yaml` als unverändert führt, denn eine neue Fassung ist ein `spec`-Lauf. Außerdem muss der Inhalt zu `area` und
`keywords` aus `auftrag.yaml` passen. Die Einträge aus dem Auftrag, in deren Bereich der Fakt fällt, nehmen die neue ID in `basedOn` auf. Ihre Gültigkeit,
`summary` und `status` bleiben. Neue Einträge und neue Quellen entstehen dabei nie. Fehlt eine Verbindung oder ein Ablauf als Eintrag, nennt der Agent das
im PR-Text unter „Folgelauf“. Beides trägt `lastChange.type: korrektur`, bei der Lücke steht „Lücke“ in der `note`. Der Validator im PR-Modus prüft,
dass ein neuer Fakt denselben Typ trägt wie die geänderten Einträge des PR.

## Prüfung

`check --step propose` prüft, ob der Entwurf zum Lauf passt: Jeder belegte Kandidat steht als Fakt mit der vergebenen ID da
(oder `proposal.md` nennt die Kandidaten- oder Fakt-ID unter Folgelauf oder Entscheidung, eine Dopplung in einer Zeile mit „Weggelassen“), die Aussage ist die übernommene, der `locator` der aus
`verified.yaml`, `lastChange.type` der Modus des Laufs und bei `spec` der alte Fakt `entfallen`. Hat die Quelle laut `sources.yaml` dieselbe Version wie im Bestand, ist `abweichend` im Modus `spec` kein neuer Fakt: Der Kandidat muss in `proposal.md` genannt sein (eigener `korrektur`-Lauf); auch ein in `data/` geschriebener neuer Fakt oder `entfallen` wird dann gemeldet. Fehlt `sources.yaml` oder der Eintrag der Quelle, gilt wie bisher die neue Version. Weicht bei gleicher Version nur der Hash ab (Verfahrenswechsel, neu veröffentlichte Seite) und der Text nicht, zieht ein eigener `korrektur`-PR nur `sha256` und `retrieved` der Quelle nach (`revision` +1, `note`), die Fakten bleiben unverändert. Fakt-IDs, die `assign-ids` nicht
vergeben hat, ein abweichender `factPrefix` und eine `proposal.md` mit falschen oder leeren Abschnitten werden gemeldet. Die Prüfung läuft gleich nach dem Agenten; Änderungen aus dem Review (`fix`) wertet sie nicht. Schema,
Reihenfolge und Textregeln prüft weiter der Validator in `validate`, die fachliche Prüfung bleibt in `review`.

## Wer liest das Ergebnis

`validate`, `pr`.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
