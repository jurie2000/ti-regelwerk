# Playbook: Ablauf eines Architektur-Reviews

Arbeite die Phasen in dieser Reihenfolge ab. Jede Phase beantwortet feste **Architekturfragen (AF)**; die Antworten landen im Report-Abschnitt „Antworten auf die Architekturfragen“.

## Phase 1 – Struktur erfassen

1. Build-Module (Gradle-Subprojekte, Maven-Module, Workspace-Pakete) und ihre Rolle auflisten.
2. Top-Level-Pakete bzw. Ordner je Modul erfassen und einordnen: nach Schicht (`controller`, `service`, `repository`), nach Feature (`patient`, `rezept`) oder gemischt.
3. Im Frontend: Ordnerstruktur (`features/`, `pages/`, `components/`, `shared/`, `api/`).

- **AF-1** Welches Architekturmuster ist erkennbar (Schichten, hexagonal, modularer Monolith, Microservices, Feature-Struktur)?
- **AF-2** Wird es konsequent angewendet oder gibt es mehrere konkurrierende Strukturen?

## Phase 2 – Soll ermitteln

SKILL.md, Abschnitt 3.

- **AF-3** Gibt es eine dokumentierte Zielarchitektur, und wird sie durch Tests abgesichert?

## Phase 3 – Abhängigkeitsrichtung

Prüfe, ob Abhängigkeiten von außen nach innen zeigen: Web/Adapter → Anwendung → Fachkern. Suche im Fachkern nach Importen aus Framework, Persistenz, HTTP, Messaging.

- **AF-4** Ist der Fachkern frei von Infrastruktur- und Framework-Abhängigkeiten, soweit das Soll es verlangt?
- **AF-5** Werden Schichten übersprungen (z. B. Controller greift direkt auf Repository zu)?

## Phase 4 – Zyklen

Ermittle Zyklen auf Modulebene und auf Paketebene (Top-Level-Pakete bzw. Feature-Ordner).

- **AF-6** Gibt es zyklische Abhängigkeiten, und wo lassen sie sich am günstigsten auftrennen?

## Phase 5 – Fachliche Schnitte und Kohäsion

Prüfe, ob Code, der sich gemeinsam ändert, zusammenliegt. Ein Feature, für das jede Änderung Dateien in fünf Top-Level-Ordnern berührt, ist schlecht geschnitten.

- **AF-7** Entsprechen Module bzw. Pakete fachlichen Bereichen mit klarer Verantwortung?
- **AF-8** Gibt es Sammelmodule, in denen Fachlogik verschiedener Bereiche landet?

## Phase 6 – Grenzen und Schnittstellen

- **AF-9** Greifen Module nur über eine öffentliche API aufeinander zu, oder nutzen sie Interna und fremde Tabellen?
- **AF-10** Werden externe Modelle (fremde APIs, FHIR, Konnektor-Antworten, generierte Clients) an der Grenze übersetzt, bevor sie in den Fachkern gelangen?

## Phase 7 – Stack-spezifische Regeln

Prüfe die geladenen Stack-Regeln (ASB, AKT, ARE, ATS). Melde ein Problem nur einmal, unter der spezifischsten Regel.

- **AF-11** Werden die Strukturmittel des Frameworks (Gradle-Module, `internal`, Spring Modulith, Feature-Ordner, Pfad-Aliase) zur Absicherung der Grenzen genutzt?

## Phase 8 – Absicherung und Report

1. Für jede verletzte oder wichtige Regel einen Architekturtest vorschlagen.
2. Findings bilden, bewerten, sortieren (SKILL.md, Abschnitte 5 und 6).
3. Maßnahmenplan: **Zuerst** Zyklen und Kernabhängigkeiten auflösen, **dann** Grenzen schärfen, **dann** Architekturtests in der CI verankern.

- **AF-12** Welche drei Änderungen würden die Struktur am stärksten verbessern?
