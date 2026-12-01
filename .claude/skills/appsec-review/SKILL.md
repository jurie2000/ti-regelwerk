---
name: appsec-review
description: Prüft Code, Pull Requests und ganze Projekte auf Sicherheitslücken und liefert priorisierte Findings mit Fixes als Code. Deckt allgemeine Themen nach OWASP Top 10 und ASVS ab (Zugriffskontrolle, Authentifizierung, Injection, XSS, Secrets, Kryptografie, Abhängigkeiten, SSRF, Uploads, Logging) und wendet zusätzliche Regeln für Spring Boot, Kotlin, React, TypeScript sowie für Gesundheitsdaten (DSGVO Art. 9, FHIR, ePA, Telematikinfrastruktur) an. Verwende diesen Skill immer, wenn Code oder ein PR auf Sicherheit, Schwachstellen, Angriffsfläche, Härtung, Datenschutz oder Compliance geprüft werden soll, auch wenn nicht ausdrücklich „Security“ oder „Review“ gesagt wird, und wenn Begriffe wie OWASP, CVE, XSS, CSRF, SQL-Injection, IDOR, JWT, OAuth2, Spring Security, CORS, CSP, Secrets, npm audit, Dependency-Check oder Threat Model fallen. Nicht für Penetrationstests gegen laufende Systeme, nicht für allgemeine Clean-Code-Reviews (dafür clean-code-review) und nicht für Testabdeckung (dafür test-coverage-review).
---

# Security Review

Bewerte, welche Sicherheitslücken der Code enthält und wie gut er gehärtet ist. Arbeite den Ablauf in `references/playbook.md` Schritt für Schritt ab; dieses Dokument legt Umfang, Regeln, Bewertung und Report fest.

## Grundsätze

- **Statische Prüfung.** Bewerte Code, Konfiguration und Abhängigkeiten. Greife keine laufenden Systeme an und sende keine Angriffs-Requests.
- **Keine funktionierenden Exploits.** Beschreibe das Angriffsszenario in ein bis zwei Sätzen so, dass das Risiko klar ist; liefere den Fix als Code, nicht den Angriff.
- **Secrets nie wiedergeben.** Gefundene Schlüssel, Passwörter und Tokens im Report maskieren (`sk_live_****3f9a`), nur Fundstelle und Art nennen.
- **Belegbar bleiben.** Melde nur, was im Code nachvollziehbar ist. Wo Laufzeitkonfiguration fehlt (z. B. Reverse-Proxy, Cloud-Settings), als „nicht prüfbar“ kennzeichnen statt zu raten.

## 1. Prüfumfang festlegen

- **Pull Request:** Geprüft werden alle hinzugefügten oder geänderten Zeilen. Datenflüsse werden aber bis zur Quelle bzw. Senke außerhalb des Diffs verfolgt, weil Lücken oft erst im Zusammenspiel entstehen.
- **Projekt oder Modul:** Geprüft wird alles, mit Fokus auf Einstiegspunkte (Controller, Listener, Routen, Uploads) und auf Code, der sensible Daten verarbeitet.
- **Fundstellen** immer als `Pfad:Zeile`.

## 2. Stack erkennen und Regeln laden

| Datei | Regeln | Laden wenn |
|---|---|---|
| `references/playbook.md` | Ablauf und Sicherheitsfragen | immer |
| `references/allgemein.md` | S-01 bis S-14 | immer |
| `references/spring-boot.md` | SSB-01 bis SSB-11 | `spring-boot` in `build.gradle(.kts)`/`pom.xml` |
| `references/kotlin.md` | SKT-01 bis SKT-08 | `.kt`-Dateien oder Kotlin-Plugin im Build |
| `references/react.md` | SRE-01 bis SRE-10 | `react` in `package.json` |
| `references/typescript.md` | STS-01 bis STS-08 | `tsconfig.json` oder `.ts`/`.tsx`-Dateien |
| `references/gesundheitsdaten.md` | GD-01 bis GD-08 | Hinweise auf Gesundheitsdaten (siehe unten) oder auf Wunsch |
| `assets/report-vorlage.md` | Report | immer |

**Hinweise auf Gesundheitsdaten:** FHIR/HL7-Bibliotheken (z. B. HAPI FHIR), Begriffe wie `Patient`, `Diagnose`, `Befund`, `KVNR`, `ePA`, `eRezept`, `KIM`, `Konnektor`, `SMC-B`, `HBA`, `gematik`, `ICD`, oder die Person nennt den E-Health-Kontext.

## 3. Projektkonventionen und vorhandene Werkzeuge ermitteln

Suche nach `SECURITY.md`, Threat Models, Security-Konfiguration und Scanner-Konfiguration (OWASP Dependency-Check, `osv-scanner.toml`, Snyk, Trivy, Semgrep, CodeQL, `.gitleaks.toml`, Renovate/Dependabot). Dokumentierte, begründete Ausnahmen (z. B. `suppressions.xml` mit Begründung) gelten als akzeptiertes Risiko und werden nicht als Finding, sondern unter „Akzeptierte Risiken“ aufgeführt. Nenne die Quellen im Report-Kopf, sonst „keine gefunden“.

## 4. Bewerten

- Ein **Vorkommen** ist eine Stelle, die eine Regel verletzt. Gleiche Regel + gleiche Ursache an mehreren Stellen = **ein Finding** mit allen Fundstellen.
- Ein Vorkommen ist kein Verstoß, wenn eine **Ausnahme** der Regel greift oder eine wirksame Gegenmaßnahme an anderer Stelle nachweisbar ist (z. B. zentrale Validierung, Filter). Nenne die Gegenmaßnahme dann in einem Halbsatz.

**Schweregrad pro Finding:**
- *Kritisch:* ohne Anmeldung ausnutzbar und führt zu Codeausführung, Übernahme von Konten oder Abfluss vieler Datensätze; produktiv nutzbares Secret im Repository.
- *Hoch:* angemeldete Nutzende erreichen fremde Daten oder Funktionen (IDOR, fehlende Rollenprüfung); Injection hinter Login; Stored XSS; bekannte CVE mit erreichbarem Codepfad.
- *Mittel:* Ausnutzung braucht besondere Bedingungen; Reflected XSS; fehlende Härtung mit realem Risiko (CORS-Wildcard mit Credentials, fehlendes Rate-Limiting am Login); sensible Daten in Logs.
- *Niedrig:* Defense-in-Depth-Lücken mit geringem Risiko (fehlende Security-Header, ausführliche Fehlermeldungen ohne sensible Inhalte).
- *Info:* Empfehlungen ohne konkrete Schwachstelle.

**Gesundheitsdaten:** Ist `gesundheitsdaten.md` geladen, steigt der Schweregrad jedes Findings, das zur Offenlegung oder Veränderung personenbezogener Gesundheitsdaten führen kann, um eine Stufe (maximal Kritisch).

**Status pro Regel:** ✅ 0 Verstöße · 🟡 nur Niedrig/Info · 🔴 mindestens ein Mittel, Hoch oder Kritisch · – nicht anwendbar · ❔ nicht prüfbar (fehlende Informationen).

**Erfüllungsgrad pro Bereich** = (✅ + 0,5 × 🟡) / Regeln ohne „–“ und „❔“, auf ganze Prozent gerundet.

**Gesamtrisiko** = höchster Schweregrad unter allen Findings.

## 5. Findings formulieren

Jedes Finding enthält:
- Schlüssel `Regel-ID · Pfad · Symbol`, damit es in späteren PRs wiedererkannt wird
- Zuordnung zu OWASP Top 10 (2021) und CWE, soweit eindeutig (z. B. `A01 · CWE-639`)
- Fundstelle(n) und kurzen Codeausschnitt
- **Angriffsszenario** in ein bis zwei Sätzen: wer, über welchen Einstiegspunkt, mit welcher Folge
- **Fix als Code** im Stil des Projekts, dazu bei Bedarf ein Test, der die Lücke künftig absichert

Sortierung: Schweregrad (Kritisch → Info), dann Bereich (Allgemein, Gesundheitsdaten, Spring Boot, Kotlin, React, TypeScript), dann Regel-ID, dann Pfad. Die ersten 10 Findings ausführlich, weitere als Kurzliste.

## 6. Report

Erstelle den Report exakt nach `assets/report-vorlage.md`. Beantworte darin die Sicherheitsfragen aus dem Playbook knapp und mit Codebezug. Bei einem Kritisch-Finding steht es zusätzlich ganz oben unter „Sofort handeln“.
