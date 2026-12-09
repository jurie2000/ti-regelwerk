# Auftrag klären

Macht aus einem vagen Satz einen konkreten Auftrag oder eine Auskunft. Das passiert vor dem Lauf, es gibt also noch keine
Lauf-ID und keinen Worktree.

**Eingabe:** Satz des Nutzers, zum Beispiel „korrektur Verbindung zwischen Konnektor und Kartenterminal stimmt nicht“
**Ausgabe:** Der bestätigte Auftrag für `prepare` oder eine Auskunft ohne Lauf

## Ablauf

1. Das Script `find` sucht im Satz Begriffe in `data/` und nennt Belege. Es prüft vorher, ob `data/` im Haupt-Checkout dem Stand von
   `origin/main` entspricht, sonst bricht es mit einer Abhilfe ab.
2. Besteht der Auftrag nur aus einem Modus und Kennungen, die es in `data/` gibt (`onlyIds: true`, auch ein leerer Auftrag oder nur der Modus), entfällt die Klärung.
   Der Auftrag geht unverändert an `prepare`.
3. Sonst deutet das LLM (Skill `spec-sync-klaeren`) die Absicht und vergleicht die Belege mit deiner Option. Die Option `neu`,
   `spec` oder `korrektur` ist nur ein Hinweis, denn sie kann falsch sein.
4. Du bestätigst den Auftrag mit einer Frage. Weitere Fragen gibt es nur bei mehreren oder unsicheren Treffern, höchstens zwei Runden.
5. Das Ergebnis ist entweder eine Auskunft mit Fundstellen, dann endet es ohne Lauf, oder der bestätigte Auftrag.

## Allein ausprobieren

Dieser Schritt lässt sich ohne die ganze Pipeline prüfen. Es gibt drei Wege, vom einfachsten bis zum gründlichsten.

**1. Mit dem LLM, bis zum fertigen Auftrag.** Im Haupt-Checkout, nach `git pull`:

```
/spec-sync --stop-after klaeren korrektur Verbindung zwischen Konnektor und Kartenterminal stimmt nicht
```

Das führt `find`, die Rückfragen und die Bestätigung aus und hält dann an. Es entsteht kein Lauf, kein Worktree und kein Branch.
Am Ende steht der Auftrag, so wie `prepare` ihn bekäme, zum Beispiel `korrektur konnektor-ehealth-kartenterminal`. Ein Satz ohne Modus,
etwa „Ist der Kartenleser schon aufgenommen?“, endet mit einer Auskunft statt mit einem Auftrag.

**2. Nur die Belege, ohne LLM.** Im Haupt-Checkout:

```
./gradlew -q :tooling:sync:run --args="find --text 'Verbindung zwischen Konnektor und Kartenterminal'"
```

Die Ausgabe ist YAML. Erwartet wird zum Beispiel `how: exact` für beide Komponenten und unter `links` die Verbindung mit `ends: both`.
Ein Tippfehler erscheint als `how: similar`, ein Kürzel oder verbotenes Wort als `how: synonym`. Weicht `data/` von `origin/main` ab,
bricht der Befehl mit einer Abhilfe ab. Das ist gewollt.

**3. Die automatischen Tests dieses Schritts.**

```
./gradlew :tooling:sync:test --tests 'de.tiregelwerk.sync.klaeren.*'
```

`SearchTest` prüft vage Sätze gegen einen kleinen Beispielbestand, `SearchRealDataTest` gegen die echten Daten und `FindTest` den Ablauf
mit Git, also den Stand von `data/`, den Schnellpfad und die Synonyme.

Der Trockenlauf `dry-run` ruft diesen Schritt nicht auf. Er beginnt mit `triage`, denn die Klärung liefert nur den Auftrag dafür.

## Wer macht was

| Aufgabe | Wer | Wie |
|---|---|---|
| Begriffe im Satz den Einträgen in `data/` zuordnen | Script | Namen, Aliase, Kennungen und Synonyme aus `rules/vocabulary.yaml` |
| Verbindungen, Abläufe, Regeln und Fakten zu den Treffern nennen | Script | Beide Enden einer Verbindung genannt oder eines |
| Tippfehler und Namensteile erkennen | Script | Als `similar` und `part` markiert, nie als sicher |
| Absicht deuten, Fragen stellen, Auftrag schreiben | LLM | Fragen dürfen Modellwissen nutzen, markiert als Vermutung |
| Auftrag bestätigen | Mensch | Eine Frage im Normalfall |

Das Script urteilt nie, ob etwas „aufgenommen“ ist. Es nennt nur Belege. Ein ähnliches Wort würde sonst falsche Sicherheit vortäuschen.

## Umsetzung: `umsetzung/Find.kt`, `Search.kt`, `Text.kt`

| Was passiert | Wozu | Funktion |
|---|---|---|
| Stand prüfen, Daten und Vokabular laden, Ergebnis bauen | Ablauf von `find` | `Find.run` |
| Nur im Haupt-Checkout arbeiten | Ein Worktree hat einen anderen Stand | `Git.requireMainCheckout` |
| `data/` und `rules/vocabulary.yaml` mit `origin/main` vergleichen | Ein veralteter Bestand würde „nicht gefunden“ vortäuschen | `Find.state`, `Find.differing` |
| Abkürzungen und verbotene Wörter der Begriffe lesen | „Kartenleser“ führt zum eHealth-Kartenterminal | `Find.synonyms`, `Vocabulary.read` |
| Satz durchsuchen und Belege sammeln | Kern der Suche | `Search.run` |
| Kennungen im Satz erkennen und aus der Namenssuche nehmen | `F-KT-001` darf nicht den Alias KT treffen | `Search.run`, `Search.wordRegex` |
| Komponenten und Abläufe über Name, Alias und Kennung treffen | Exakte Treffer, Synonyme, Namensteile, Tippfehler | `Search.entryHits`, `Search.synonymHits`, `Search.fuzzyHits` |
| Quellen über Kennung und Titel treffen | „Ist gemSpec_KT drin?“ | `Search.sourceHits` |
| Verbindungen, Paare ohne Verbindung, Abläufe und Regeln zu den Komponenten | Beziehungen aus dem Satz | `Search.links`, `Search.unlinkedPairs`, `Search.flows`, `Search.rules` |
| Fakten mit den Inhaltswörtern des Satzes suchen | Treffer ohne Eintrag, zum Beispiel für „TLS“ | `Search.facts` |
| Wörter vereinheitlichen, Tippfehler und Funktionswörter erkennen | Grundlage für alle Treffer | `tokens`, `similar`, `STOPWORDS`, `contentWords` |
| Wörter eines Auftrags zerlegen und `data/` laden, gemeinsam mit `triage` | Kein Querimport zwischen den Schritten | `Words.split`, `Catalogs.load`, `Catalogs.knownIds` |

Der Aufruf lautet `find --text '<Satz>'` im Haupt-Checkout. Er liest nur, schreibt nichts und braucht kein Netz außer dem
`git fetch` für den Vergleich. Ist `origin/main` nicht abrufbar, steht das im Feld `state` und die Suche läuft trotzdem.
`hits` und `unrecognized` zeigen höchstens zehn Einträge, `links`, `flows`, `rules`, `unlinkedPairs` und `facts` höchstens fünf. Das Feld `truncated` nennt jede gekürzte Liste mit ihrer vollen Länge, zum Beispiel `facts: 45`.

## Prüfung

Es gibt kein Script, das das Gespräch prüft. Abgesichert ist es durch die Bestätigung des Nutzers und durch die Prüfungen
danach. `triage` leitet aus dem bestätigten Auftrag `ids` exakt ab, und `check --step triage` vergleicht die Datei damit.
Zusätzlich fragt `triage` bei `neu` für eine Quelle, die es in `data/` schon gibt, ob `spec` gemeint ist. Ein `spec` ohne betroffene Quelle
hält an und fragt, ob `neu` gemeint ist.

## Wer liest das Ergebnis

`prepare` übernimmt den bestätigten Auftrag, danach arbeitet `triage` damit.

Wann der Lauf anhält, steht im Block `klaeren` und je Schritt unter `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
