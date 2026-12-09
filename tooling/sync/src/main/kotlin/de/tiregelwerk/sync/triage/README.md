# 1 triage

Übersetzt den Freitext-Auftrag in eine feste Datei, mit der die Scripts suchen können. Was sich ohne Sprachverständnis
ableiten lässt, macht ein Script. Nur der Rest ist Aufgabe eines LLM.

**Eingabe:** `auftrag` aus `state.json`
**Ausgabe:** `triage.yaml` mit `mode`, `area`, `keywords`, `sourceHints`, `ids` und `question`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Ablauf

1. Das Script `triage` liest den Auftrag und legt `triage.yaml` an. Es füllt `mode`, `ids` und die Quellen, die im Auftrag
   stehen.
2. Hat das Script etwas nicht verstanden, setzt es `question`. Dann endet der Schritt hier und der Lauf wartet auf einen Menschen.
3. Sonst ergänzt das LLM (Skill `spec-sync-triage`, Teil 1) nur `area`, `keywords` und weitere `sourceHints`. Ist ihm der Bereich
   unklar, setzt es selbst eine `question`, und der Lauf hält ebenfalls an.
4. Das Script `check --step triage` vergleicht die Datei mit dem Auftrag und mit den Quellen in `data/`.

Der Auftrag eines Laufs bleibt gleich. Liegt `triage.yaml` schon vor, bricht `triage` ab. Wer den Auftrag ändern will, startet
mit `prepare` einen neuen Lauf.

## Wer macht was

| Feld | Wer | Wie |
|---|---|---|
| `mode` | Script | Erstes Wort des Auftrags. Ein leerer Auftrag heißt `spec`. |
| `ids` | Script | Nur bei `korrektur`. Wörter, die genau einer Fakt-, Eintrags- oder Quellen-ID in `data/` entsprechen. Ein Eintragsname wie `konnektor` zählt dabei als Kennung und nimmt den ganzen Eintrag mit seinen Quellen in den Umfang auf. |
| `sourceHints` | Script und LLM | Das Script nimmt Quellen, die im Auftrag stehen, und die Quelle jedes genannten Fakts. Das LLM ergänzt Dokumentnamen. |
| `question` | Script oder LLM | Das Script bei fehlendem Modus, bei unbekannter oder kleingeschriebener Fakt-ID, bei Fakt-IDs außerhalb von `korrektur`, bei `korrektur` ohne bekannte Kennung und bei `neu` für eine Quelle, die es in `data/` schon gibt. Das LLM, wenn der Bereich unklar ist. |
| `area` | LLM | Der Bereich in einem Satz. |
| `keywords` | LLM | Drei bis zehn Stichworte, auch Kürzel und Langform. Bei einem Auftrag, der nur den Modus nennt, bleibt die Liste leer. |

Warum ein LLM für die letzten beiden Felder? Aus „Kartenterminal und Konnektor“ müssen Dokumentnamen und Aliasse
abgeleitet werden, und das braucht Sprachverständnis. Die Dokumentnamen stammen dabei aus dem Modellwissen, es wurde
noch nichts bei gematik nachgeschlagen. Bei `korrektur` liest das LLM zusätzlich den genannten Fakt in `data/facts`
und übernimmt dessen Begriffe.

## Umsetzung: `umsetzung/Triage.kt`

| Was passiert | Wozu | Funktion |
|---|---|---|
| Datei anlegen, nichts überschreiben | Ein bereits ergänztes `triage.yaml` geht nicht verloren | `run` |
| Auftrag aus `state.json` lesen | Gleiche Quelle für Script und Prüfung | `auftrag` |
| Modus, Kennungen, Quellen und Fragen ableiten | Alles, was ohne Sprachverständnis sicher ist | `derive` |

Der Aufruf lautet `triage --run <Lauf-ID> --root <Worktree>`. Es legt nur `triage.yaml` an. Als Wörter des Auftrags gelten Buchstaben,
Ziffern, `_`, `.` und `-`. Alles andere trennt, sodass Klammern oder ein Semikolon neben einer Kennung nicht stören.

## Prüfung: `pruefung/TriageCheck.kt`

Das Script `check --step triage` meldet alle Probleme gesammelt. Fehlt dafür `state.json` oder `data/`, meldet es einen Dateifehler
und überspringt nichts. Der Aufruf in `scope` und der Trockenlauf prüfen nur den Aufbau, also die ersten beiden Zeilen der Tabelle.

| Was geprüft wird | Wogegen es schützt | Funktion |
|---|---|---|
| `mode` ist gültig, außer bei gesetzter `question` | Unbekannter Modus | `triageFields` |
| `keywords`, `sourceHints` und `ids` sind Listen | Kaputtes YAML vom LLM | `triageFields` |
| `mode`, `ids` und die genannten Quellen stimmen mit dem Auftrag überein | Das LLM ändert still, was das Script ableitet | `triageAgainstAuftrag` |
| Eine vom Script verlangte `question` fehlt nicht | Das LLM überschreibt die Rückfrage und der Lauf geht weiter | `triageAgainstAuftrag` |
| Drei bis zehn `keywords`, bei nur dem Modus im Auftrag keine | Zu enge oder zu breite Suche | `triageAgainstAuftrag` |
| `area` ist gesetzt | Fehlender Bereich für die spätere Prüfung | `triageContent` |
| Bei `spec` und `korrektur` trifft jeder Dokumentname eine Quelle in `data/` | Ein erfundener Name lässt den Lauf still leer laufen | `unknownHints` |

Bei `neu` wird der Dokumentname nicht gegen `data/` geprüft, denn die Quelle ist neu. Dort fangen der Katalog aus `discover` und
der `lueckenpruefer` falsche Namen ab. Ob die Stichworte fachlich passen, prüft kein Script. Der Trockenlauf ruft `triage` nicht auf und prüft den Inhalt nicht gegen den Auftrag, dort liefern feste Dateien die Ausgabe des LLM.

## Wer liest das Ergebnis

`discover` und `scope` suchen mit `keywords` und `sourceHints` per Teilstring.

Wann der Lauf anhält, steht unter `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
