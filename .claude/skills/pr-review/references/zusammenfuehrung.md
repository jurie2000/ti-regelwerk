# Regeln zum Zusammenführen

## 1. Gemeinsame Schweregradskala

| Gemeinsam | Security | Test, Clean Code, Architektur, Performance, Observability |
|---|---|---|
| **Blocker** | Kritisch | – |
| **Hoch** | Hoch | Hoch |
| **Mittel** | Mittel | Mittel |
| **Niedrig** | Niedrig | Niedrig |
| **Info** | Info | – |

Nur Security kann Blocker erzeugen. Ausnahme: Ein Fach-Report markiert ein Finding ausdrücklich als Datenverlust- oder Ausfallrisiko in Produktion (z. B. Retry ohne Grenze auf nicht idempotente Zahlungs- oder Übermittlungsoperation); dann Blocker mit Begründung.

## 2. Deduplizieren

Zwei Findings gelten als **dasselbe Problem**, wenn sie dieselbe Stelle betreffen (gleicher Pfad und gleiches Symbol oder überlappende Zeilen) **und** dieselbe Ursache haben.

- Daraus wird **ein** konsolidiertes Finding.
- **Schweregrad:** der höchste der beteiligten Findings.
- **Federführende Sicht** (bestimmt Titel und Fix) in dieser Reihenfolge: Security, Testabdeckung, Performance, Observability, Architektur, Clean Code. Ausnahme: Ist eine andere Sicht deutlich spezifischer (z. B. Performance bei N+1, das Clean Code nur als Komplexität meldet), führt diese.
- Die übrigen Sichten stehen als „auch gemeldet von“ mit ihrem Schlüssel.
- Fixes ergänzen sich: Enthält ein nicht federführendes Finding einen zusätzlichen sinnvollen Teil (z. B. den Regressionstest aus dem Test-Review), wird er übernommen.

Gleiche Stelle, **verschiedene Ursachen** (z. B. Methode ist zu lang *und* hat einen Injection-Fehler): getrennte Findings, aber im Report direkt nacheinander mit Verweis.

## 3. Konflikte

Ein Konflikt liegt vor, wenn Empfehlungen sich widersprechen, z. B.:
- Performance empfiehlt einen Cache, Clean Code bewertet zusätzliche Schicht als YAGNI.
- Architektur empfiehlt einen Port mit Adapter, Clean Code sieht eine Abstraktion mit nur einer Implementierung.
- Observability empfiehlt ausführlicheres Logging, Security warnt vor sensiblen Daten in Logs.

Vorgehen:
1. Security hat Vorrang vor allen anderen Sichten.
2. Sonst entscheidet der belegte Bedarf: Gibt es eine Messung, Anforderung oder dokumentierte Entscheidung (ADR), gewinnt die Sicht, die sich darauf stützt.
3. Ohne Beleg: beide Positionen in je einem Satz darstellen und eine Empfehlung mit Begründung geben. Konflikte nie stillschweigend auflösen.

## 4. Entscheidung

Standard, sofern das Projekt keine eigenen Merge-Kriterien festlegt:

| Entscheidung | Bedingung |
|---|---|
| 🔴 **Blockiert** | mindestens ein Blocker, **oder** ein Hoch-Finding aus Security, **oder** ein Secret im Diff |
| 🟡 **Mergebar mit Auflagen** | sonst mindestens ein Hoch-Finding aus einer anderen Sicht, **oder** ein Mittel-Finding aus Security, **oder** Diff-Coverage unter der Schwelle des Test-Reviews |
| 🟢 **Mergebar** | nur Mittel-, Niedrig- oder Info-Findings außerhalb von Security |

**Auflagen** sind die Findings, die vor dem Merge behoben werden müssen (alle, die zur Entscheidung 🔴 oder 🟡 geführt haben). Alle übrigen Findings sind **Empfehlungen** und können als Ticket nachgezogen werden.

Fehlt eine Pflicht-Sicht (Security, Testabdeckung oder Clean Code) wegen eines Fehlers, lautet die Entscheidung höchstens 🟡 mit der Auflage, die Sicht nachzuholen.
