---
description: Gesamt-Review eines PRs oder Branches mit allen passenden Fach-Agents und Merge-Entscheidung
argument-hint: "[Basisbranch] [vollständig | sicht1,sicht2]"
---

Führe ein Gesamt-Review nach dem Skill `pr-review` durch (`.claude/skills/pr-review/SKILL.md`).

Argumente: $ARGUMENTS
- Erstes Argument: Basisbranch (Standard: `main`, sonst `master` oder `develop`).
- „vollständig“: alle sechs Sichten ausführen.
- Kommagetrennte Sichten (z. B. `security,performance`): nur diese ausführen.

Starte die ausgewählten Fach-Agents parallel und liefere am Ende den konsolidierten Report.
