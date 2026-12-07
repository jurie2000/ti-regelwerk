# 2 discover

Baut den Katalog möglicher Dokumente und wählt im Modus `neu` die passenden aus.

**Eingabe:** `triage.yaml`, [`rules/discover.yaml`](../../../../../../../../../rules/discover.yaml)
**Ausgabe:** `catalog.yaml`, `selection.yaml`, `selection-review.yaml`

Dateien ohne Pfadangabe liegen unter `runs/<id>/`.

## Umsetzung

1. Script `discover` (`umsetzung/Discover.kt`): sammelt Dokumentlinks und markiert Treffer mit `hit`.
2. Nur Modus `neu`, LLM (Skill `spec-sync-triage` Teil 2): jeden Treffer wählen oder begründet ausschließen.
3. Agent `lueckenpruefer`: sucht Lücken in der Auswahl. Das LLM entscheidet jede Lücke einmal.

## Prüfung

Script `check --step triage` (`pruefung/SelectionCheck.kt`): jeder Treffer und jede Lücke ist entschieden und
begründet, ausgeschlossene und als Lücke genannte URLs stehen im Katalog, im Modus `neu` ist die Lückenprüfung gelaufen.

**Nicht geprüft:** ob die Begründungen inhaltlich stimmen.

## Wer liest das Ergebnis

`scope` übernimmt die gewählten Dokumente als neue Quellen.

Wann der Lauf anhält: `haltepunkt` im [Playbook](../../../../../../../../../playbooks/spec-sync.yaml).
