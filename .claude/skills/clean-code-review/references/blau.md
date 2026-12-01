# Blauer Grad (nur B-01)

## B-01 · YAGNI (You Ain't Gonna Need It)
- **Signale:** ungenutzte Klassen, Methoden, Parameter oder Konfigurationsoptionen; Abstraktion mit genau einer Implementierung ohne erkennbaren Grund; Erweiterungs- oder Plugin-Mechanismus ohne Anwendungsfall; tote oder auskommentierte Codepfade, ungenutzte Feature-Flags; Hinweise wie „für später“.
- **Nachweis „ungenutzt“:** nur melden, wenn die Nichtverwendung belegbar ist (Repo-Suche oder bei fehlendem Repo-Zugriff: nicht-öffentliches Symbol ohne Verwendung im Prüfumfang). Sonst kein Finding.
- **Fix:** entfernen.
- **Ausnahme:** öffentliche Bibliotheks-APIs mit Kompatibilitätsverpflichtung; dokumentierte Erweiterungspunkte mit konkretem Bedarf.
- **Abwägung mit G-01:** Abstraktion erst, wenn die zweite Variante real existiert.
