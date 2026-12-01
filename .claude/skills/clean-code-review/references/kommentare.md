# O-05 · Kommentare (Oranger Grad)

**Prüffrage pro Kommentar:** Sagt er etwas, das der Code nicht sagt? Wenn nein → Verstoß. Ist der Kommentar nur nötig, weil der Code unklar ist → Fix ist die Codeverbesserung, danach entfernen.

**Nicht anwendbar:** keine Kommentare im Prüfumfang.

## Verstoß (entfernen oder durch Code ersetzen)
- Wiederholt den Code: `// Zähler erhöhen` über `count++`.
- Ersetzt einen Namen: `// berechnet den Bruttopreis` über `Preis()` → `BruttoPreis()`.
- Überschrift über einem Block → Extract Method, Kommentar wird Methodenname.
- Veraltet oder widerspricht dem Code.
- Auskommentierter Code.
- Änderungsprotokolle, Autoren- und Datumszeilen.
- Rauschen und Banner: `// Konstruktor`, `// Getter`, Trennlinien.
- `TODO`/`FIXME` ohne Begründung oder Ticketbezug.

## Kein Verstoß
- Begründung einer nicht offensichtlichen Entscheidung.
- Workaround mit Bezug zur Ursache.
- Warnung vor Folgen (Thread-Sicherheit, Seiteneffekte, Reihenfolge).
- Fachlicher oder rechtlicher Hintergrund.
- API-Dokumentation (Docstring, Javadoc), die mehr sagt als die Signatur.
- Erläuterung eines unvermeidbar komplexen Musters (Regex, Algorithmus).

## Beispiel
Vorher:
```python
# Preis berechnen
p = m * e
# Rabatt für Stammkunden anwenden
if k == 2:
    p = p * 0.95
```
Nachher:
```python
def brutto_preis(menge, einzelpreis, kundenart):
    preis = menge * einzelpreis
    return mit_stammkundenrabatt(preis) if kundenart == STAMMKUNDE else preis
```

## Ausgabe
Pro Verstoß eine Zeile: `Pfad:Zeile` · Kommentartext (gekürzt) · „entfernen“ oder „ersetzen durch `<Name/Methode>`“.
