# Referenz-Einträge

Je Eintragsart ein vollständiger Mustereintrag nach `rules/daten.md`. Der `pruefer` vergleicht neue Einträge damit:
gleicher Aufbau, gleiche Tiefe, gleicher Ton.

- Aufbau wie ein Daten-Root (`data/…`), damit Validator und Datenlint die Muster direkt prüfen können
  (Schema aus `schema/` dazulegen).
- Anfangs aus den Test-Fixtures (`tooling/model/src/test/resources/fixtures/data/`), angepasst an `rules/daten.md`.
  Nach dem ersten abgenommenen Lauf durch echte Einträge ersetzen (PR der Art `regeln`).
- Die Inhalte sind erfunden (`gemSpec_Beispiel`) und keine Aussage über die TI.
