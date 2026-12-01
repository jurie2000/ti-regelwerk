# Allgemeine Sicherheitsregeln (S)

## S-01 Zugriffskontrolle (OWASP A01)
Default Deny: Jeder Einstiegspunkt verlangt Anmeldung, außer ausdrücklich öffentliche. Rollen werden serverseitig geprüft. Bei jedem Zugriff per ID wird die Zugehörigkeit zum Nutzenden bzw. Mandanten geprüft (IDOR, CWE-639). Prüfung im Backend, nie nur im Frontend.
Warnsignale: `findById(id)` ohne Owner-Filter, Admin-Funktionen nur im UI versteckt, Rollenprüfung per Client-Flag.

## S-02 Authentifizierung und Sessions (A07)
Passwörter mit Argon2id, bcrypt oder scrypt gehasht (nie MD5/SHA-1/SHA-256 ohne Key-Stretching). Tokens mit Ablaufzeit; JWTs prüfen Signatur, `alg` (kein `none`), `exp`, `iss`, `aud`. Session-ID wird nach Login erneuert. Logout invalidiert serverseitig. Passwort-Reset-Tokens sind zufällig, kurzlebig, einmalig.

## S-03 Injection (A03)
SQL, JPQL, NoSQL, LDAP, OS-Befehle, Templates und XPath nur parametrisiert bzw. mit sicheren APIs. Verstoß: Eingaben per String-Verkettung oder String-Template in Queries oder Befehle. Log-Injection: Zeilenumbrüche aus Eingaben neutralisieren oder strukturiert loggen.

## S-04 Eingabevalidierung und Ausgabe-Encoding
Eingaben per Allowlist validiert (Typ, Länge, Format, Wertebereich), serverseitig, an der Vertrauensgrenze. Ausgaben kontextgerecht encodiert (HTML, Attribut, URL, JavaScript). Größenlimits für Requests, Arrays und Strings.

## S-05 Secrets
Keine Zugangsdaten im Code, in Konfigurationsdateien im Repo, in Docker-Images oder CI-Dateien. Stattdessen Umgebungsvariablen, Secret-Manager oder Vault. `.env` steht in `.gitignore`. Ein Secret im Repo ist immer zu rotieren, Löschen allein reicht nicht.
Ausnahme: eindeutig als lokal markierte Dummy-Werte für Tests/Entwicklung ohne Zugriff auf echte Systeme.

## S-06 Kryptografie (A02)
TLS für jede Verbindung mit sensiblen Daten, ohne „Trust all“-Zertifikatsprüfung. Aktuelle Algorithmen (AES-GCM, RSA ≥ 3072 oder ECDSA/Ed25519), kein ECB, kein festes IV, keine Eigenbau-Kryptografie. Sicherheitsrelevante Zufallswerte aus einem kryptografischen Generator.

## S-07 Sensible Daten und Fehlermeldungen
Keine Passwörter, Tokens, Session-IDs oder personenbezogenen Daten in Logs, URLs/Query-Strings, Fehlermeldungen oder Analytics. Fehlermeldungen an Clients ohne Stacktraces, SQL-Details oder interne Pfade. Datenminimierung: nur Felder ausliefern, die der Client braucht.

## S-08 Sicherheits-Fehlkonfiguration (A05)
Kein Debug-Modus, keine Default-Zugangsdaten, keine offenen Management-Endpunkte in Produktion. CORS nur für bekannte Origins. Security-Header gesetzt (CSP, HSTS, `X-Content-Type-Options`, Frame-Schutz). Unterschiedliche Konfiguration pro Umgebung nachvollziehbar.

## S-09 Abhängigkeiten und Supply Chain (A06, A08)
Keine Abhängigkeiten mit bekannten Hoch/Kritisch-CVEs auf erreichbaren Codepfaden. Lockfiles eingecheckt, Versionen fixiert. Automatische Updates (Renovate/Dependabot) und Scans in der CI empfohlen. Unbekannte oder kaum gepflegte Pakete kritisch hinterfragen (Typosquatting).

## S-10 SSRF und ausgehende Requests (A10)
Ausgehende Requests mit URL- oder Host-Anteilen aus Eingaben nur gegen eine Allowlist. Interne Adressen (Loopback, private Netze, Cloud-Metadaten) blockiert. Redirects beim HTTP-Client bewusst konfiguriert.

## S-11 Deserialisierung, XML und Datei-Uploads (A08)
Keine Deserialisierung beliebiger Typen aus Eingaben (Java-Serialisierung, polymorphes JSON ohne Allowlist). XML-Parser mit deaktivierten externen Entitäten (XXE). Uploads: Größenlimit, Typprüfung anhand des Inhalts, zufälliger Speichername, kein Pfad aus Eingaben (Path Traversal), Entpacken nur mit Pfadprüfung (Zip Slip), Ablage außerhalb des Web-Roots.

## S-12 Missbrauch und Ressourcen
Rate-Limiting bzw. Sperren bei Login, Passwort-Reset, OTP und teuren Endpunkten. Pagination mit Obergrenze. Reguläre Ausdrücke auf Eingaben ohne katastrophales Backtracking (ReDoS). Timeouts für ausgehende Requests.

## S-13 Security-Logging und Monitoring (A09)
Anmeldungen, fehlgeschlagene Anmeldungen, verweigerte Zugriffe, Rechteänderungen und Zugriffe auf sensible Daten werden mit Zeit, Akteur und Objekt protokolliert, ohne die sensiblen Inhalte selbst zu loggen.

## S-14 Geschäftslogik und Mass Assignment (A04)
Serverseitige Prüfung von Werten, die der Client nicht bestimmen darf (Preis, Rolle, Besitzer, Status). Request-Bodies werden auf DTOs mit erlaubten Feldern gebunden, nicht direkt auf Entities. Workflows lassen sich nicht durch direkten Aufruf späterer Schritte überspringen. Race Conditions bei Kontingenten, Guthaben und Einmal-Aktionen (Sperren, Idempotenzschlüssel).
