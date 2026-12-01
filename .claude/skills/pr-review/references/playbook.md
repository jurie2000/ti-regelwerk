# Playbook: Ablauf eines Gesamt-Reviews

Jede Phase beantwortet feste **Review-Fragen (RF)**; die Antworten landen im Report.

## Phase 1 – Umfang bestimmen

1. Basis ermitteln: Zielbranch aus der Anfrage, sonst `main`, `master` oder `develop`; gemeinsamer Stand per `git merge-base <basis> HEAD`.
2. Änderungen erfassen: `git diff --stat <basis>...HEAD` und `git diff --name-status <basis>...HEAD`.
3. Geänderte Dateien einordnen: Backend-Produktivcode, Frontend-Produktivcode, Tests, Build und Abhängigkeiten, Konfiguration, Datenbank-Migrationen, Deployment, Dokumentation.
4. Bei einem Projekt-Review statt PR: gesamtes Repository, alle sechs Sichten.

- **RF-1** Was ändert der PR fachlich und technisch (2 bis 3 Sätze), und wie groß ist er?

## Phase 2 – Sichten auswählen

Security, Testabdeckung und Clean Code laufen standardmäßig (SKILL.md, Abschnitt 1). Für die übrigen gelten diese Auslöser; einer genügt:

**Auslöser A (Architektur)**
- neue oder geänderte Build-Module bzw. Workspace-Pakete, neue Abhängigkeiten in `build.gradle(.kts)`, `pom.xml`, `package.json`
- neue Top-Level-Pakete oder Feature-Ordner
- neue Importe zwischen verschiedenen Modulen oder Features
- neue Integration mit einem externen System

**Auslöser P (Performance)**
- geänderte Repositories, `@Query`, Entities oder Mappings, SQL, Migrationen mit Indizes
- neue oder geänderte Listen-, Such- oder Export-Endpunkte, Batch-Jobs, Listener
- Schleifen über Fachdaten in Services
- Frontend: Listen, Tabellen, Datenabruf, neue Abhängigkeiten, Routen

**Auslöser O (Observability)**
- neue oder geänderte externe Aufrufe (HTTP-Clients, Messaging, Konnektor/TI-Dienste)
- geänderte Fehlerbehandlung (`catch`, `runCatching`, `@ControllerAdvice`, Error Boundaries)
- Logging- oder Observability-Konfiguration, `application*.yml`, Dockerfiles, Kubernetes- oder Helm-Dateien
- neue Services, Scheduler oder Jobs

Reine Doku- oder Test-Änderungen: nur Testabdeckung (bei Tests) bzw. kein Review nötig; das im Report so festhalten.

- **RF-2** Welche Sichten laufen, welche nicht, und warum?

## Phase 3 – Fach-Reviews parallel starten

Starte alle ausgewählten Agents in **einem** Schritt parallel. Auftrag je Agent (Vorlage):

```
Prüfe den Pull Request nach deinem Skill.
- Repository: <Pfad>
- Basis: <basis>, Diff: git diff <basis>...HEAD
- Geänderte Dateien: <Liste oder Verweis>
- Kontext: <RF-1 in 2 Sätzen>
- Gib ausschließlich deinen Report nach deiner Report-Vorlage zurück.
```

Ohne Subagents: Fach-Skills nacheinander selbst anwenden (SKILL.md, Abschnitt „Wo dieser Skill läuft“).

## Phase 4 – Einsammeln und vereinheitlichen

1. Pro Report übernehmen: Prüfliste, Erfüllungsgrade, alle Findings mit Schlüssel, Schweregrad, Fundstellen und Fix.
2. Schweregrade auf die gemeinsame Skala abbilden (`zusammenfuehrung.md`, Abschnitt 1).
3. Scheitert ein Agent oder fehlt ein Report, die Sicht als „nicht geprüft“ mit Grund aufführen; nicht raten.

## Phase 5 – Deduplizieren und Konflikte klären

Nach `zusammenfuehrung.md`, Abschnitte 2 und 3.

- **RF-3** Wo melden mehrere Sichten dasselbe Problem, und wo widersprechen sich Empfehlungen?

## Phase 6 – Entscheidung treffen

Nach `zusammenfuehrung.md`, Abschnitt 4, bzw. nach den Merge-Kriterien des Projekts.

- **RF-4** Ist der PR mergebar, mergebar mit Auflagen oder blockiert, und was genau muss vorher passieren?

## Phase 7 – Report

1. Report nach `assets/report-vorlage.md`.
2. Die 15 wichtigsten konsolidierten Findings ausführlich, den Rest als Kurzliste.
3. Am Ende anbieten, die vollständigen Einzelreports auszugeben.

- **RF-5** Welche drei Punkte sollte das Team unabhängig von diesem PR als Nächstes angehen (wiederkehrende Muster aus mehreren Sichten)?
