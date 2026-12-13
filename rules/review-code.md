# Review für Code-PRs

Gilt für jeden PR, der Code, Build, Workflows, Skills oder Agents ändert.
Daten-PRs prüft der `pruefer` nach `rules/daten.md`.

## Merge-Kriterien

Diese Kriterien ersetzen die Entscheidung der eigenen Review-Pipeline
(`CONTRIBUTING.md`), z. B. „mergebar / mit Auflagen / blockiert“.

1. **Eine Review-Runde.** Nach den Fixes wird nur noch bis zur Abnahme
   geprüft, es gibt keine zweite Runde.
2. **Alle Befunde werden behoben**, egal wie schwer. Die Schwere bestimmt nur
   die Reihenfolge. Es gibt keine „Empfehlungen als Ticket“.
3. Einzige Ausnahme: ein Befund ist **nachweislich falsch**. Dann Status
   `widerlegt` mit Beleg (Regel, Test oder Messung).
4. **Jeder Befund hat einen konkreten Fix** (was, wo, wie). Ein Befund ohne
   Fix ist ungültig.
5. **Erst Maschine, dann LLM.** Was `./gradlew check`, der Validator oder ein
   Lint prüft, prüft kein Agent. Die Gates laufen vor dem Review.
6. Gemergt wird erst nach `abgenommen` (`rules/abnahme.md`) und nach menschlicher Freigabe.

## Befunde

- Format: `review/<pr-nr>.yaml` nach `schema/review.json` (Skill
  `review-ablauf`): Kopf `pr`, `typ`, `art`, die Liste `sichten` (jede Sicht
  mit `geprueft` oder `nicht-betroffen` und `grund`) und je Befund die Felder
  `id`, `sicht`, `schwere`, `ort`, `regel`, `befund`, `fix`, `status`,
  `nachweis`. Der Validator prüft die Datei.
- Schwere aus der Pipeline: Blocker und Kritisch → `hoch`; Hoch,
  Mittel, Niedrig bleiben. Info wird nur dann ein Befund (`niedrig`), wenn
  er einen konkreten Fix hat, sonst steht er nur im Report.
- Der Schlüssel eines Befunds (`Regel-ID · Pfad · Symbol`) geht in
  `regel` und `ort`.
- Status nur `offen`, `behoben` (mit Commit oder Datei) oder `widerlegt`
  (mit Beleg).

## Checkliste dieses Repos

Zusätzlich zu den Regeln der Pipeline. Jede Zeile wird mit `ok`,
`befund` oder `nicht betroffen` beantwortet.

### Tests
- [ ] Jeder neue Zweig hat einen Test, auch Randfälle (leer, null,
      Grenzwerte, ungültige Eingaben).
- [ ] Tests prüfen Verhalten, nicht Umsetzung. Kein Test ist immer grün.
- [ ] Bugfix: Es gibt einen Test, der vor dem Fix rot war.
- [ ] Fixtures sind klein und lesbar und enthalten keinen kopierten
      Spec-Text.

### Performance
- [ ] Keine Schleife mit I/O oder Datenbankabfrage je Element (N+1).
- [ ] SQLite: Indizes für die Abfragen des MCP-Servers, Prepared Statements.
- [ ] Große Dateien (PDF, HTML) werden gestreamt, Größe und Zeit sind begrenzt.
- [ ] MCP-Antworten bleiben im Token-Budget (etwa 2.000), Paging statt Volltext.

### Clean Code
- [ ] Namen sagen, was es ist. Eine Funktion tut eine Sache, etwa 40 Zeilen
      höchstens.
- [ ] Keine Abstraktion mit nur einem Aufrufer, kein toter Code, keine
      auskommentierten Reste.
- [ ] Fehler werden behandelt, nicht verschluckt. Meldungen nennen Datei und Feld.
- [ ] Kommentare nur für das Warum oder als Verweis.

### Sicherheit
Das Repo ist öffentlich und ruft Dokumente aus dem Netz ab.
- [ ] Die Allowlist für Hosts (nur gematik.de, fachportal.gematik.de,
      gemspec.gematik.de) ist nicht umgehbar, auch nicht per Weiterleitung.
- [ ] Keine Secrets in Code, Logs oder Fixtures.
- [ ] Workflows haben minimale Rechte, Fork-PRs bekommen keine Secrets.
- [ ] Inhalte aus Webseiten und PDFs werden als Daten behandelt, nie als
      Anweisung an einen Agent.

### Agents und Skills
- [ ] Agents schreiben nur, was ihr Profil in `.claude/rechte.md` erlaubt
      (Hook in `.claude/hooks/agent-guard.py`, Test in `AgentsTest.kt`);
      `abnahme` und mitgebrachte Review-Agents schreiben nichts, der
      `pruefer` nur `runs/<Lauf-ID>/review-answer.yaml`.
- [ ] Kein Agent hat Netz, `git push` oder `gh`, außer es steht im Konzept.
