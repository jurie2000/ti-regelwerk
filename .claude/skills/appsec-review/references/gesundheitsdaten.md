# Gesundheitsdaten und E-Health (GD)

Gesundheitsdaten sind besondere Kategorien personenbezogener Daten (Art. 9 DSGVO). Diese Regeln ergänzen S-Regeln um domänenspezifische Anforderungen. Sie ersetzen keine rechtliche Prüfung und keine Konformitätsbewertung nach gematik-Spezifikationen; bei TI-Bezug im Report darauf hinweisen, dass die Anforderungen gegen die jeweils gültigen Spezifikationen zu verifizieren sind.

## GD-01 Datenminimierung und Zweckbindung
Es werden nur die Gesundheitsdaten erhoben, gespeichert und ausgeliefert, die für den Zweck nötig sind. Warnsignale: komplette FHIR-Ressourcen oder Patientenobjekte an Clients, die nur Name und Termin brauchen; „für später“ gespeicherte Felder; Gesundheitsdaten in Caches oder Suchindizes ohne Notwendigkeit.

## GD-02 Keine Gesundheitsdaten an unsicheren Orten
Keine Diagnosen, Befunde, Medikationen, KVNR oder Versichertendaten in Logs, URLs/Query-Parametern, Fehlermeldungen, Exception-Texten, Analytics, Fehler-Trackern, E-Mail-Betreffzeilen oder Push-Benachrichtigungen. Testdaten und Fixtures enthalten keine echten Patientendaten.

## GD-03 Verschlüsselung
Transportverschlüsselung durchgehend, auch intern zwischen Services. Verschlüsselung ruhender Daten (Datenbank, Backups, Dateiablage); für besonders sensible Felder Feld- oder Anwendungsverschlüsselung mit Schlüsselverwaltung außerhalb der Datenbank prüfen. Exporte (PDF, CSV) geschützt.

## GD-04 Zugriffsprotokollierung
Jeder lesende und schreibende Zugriff auf Gesundheitsdaten wird mit Akteur, Zeitpunkt, Patient/Objekt und Zweck bzw. Aktion protokolliert. Das Protokoll ist vor nachträglicher Änderung geschützt und enthält selbst keine medizinischen Inhalte.

## GD-05 Strikte Patienten- und Mandantentrennung
Jeder Zugriff auf eine patientenbezogene Ressource prüft die Berechtigung des Akteurs für genau diesen Patienten bzw. diese Einrichtung (Behandlungskontext, Einwilligung, Mandant). Listen- und Suchendpunkte filtern serverseitig. Ein IDOR auf Patientendaten ist immer mindestens Hoch, in der Regel Kritisch.

## GD-06 Löschung und Aufbewahrung
Lösch- und Aufbewahrungsfristen sind im Code umgesetzt oder nachvollziehbar konfiguriert. Soft-Delete verhindert, dass gelöschte Daten weiter ausgeliefert werden. Backups und Kopien in Nebensystemen sind mitbedacht.

## GD-07 Anbindung an die Telematikinfrastruktur
Institutionen- und Heilberufsausweise (SMC-B, HBA), Konnektor-Zugangsdaten und Client-Zertifikate liegen nicht im Repository, nicht in Images und nicht in Klartext-Konfiguration. Verbindungen zum Konnektor und zu TI-Diensten prüfen Zertifikate vollständig (kein „Trust all“, keine abgeschaltete Hostname-Prüfung). Antworten aus TI-Diensten werden wie jede externe Eingabe validiert.

## GD-08 Nicht-Produktivumgebungen
Entwicklungs-, Test- und Staging-Umgebungen arbeiten mit synthetischen oder wirksam pseudonymisierten Daten. Datenbank-Dumps aus Produktion werden nicht unverändert in andere Umgebungen kopiert; Skripte dafür im Repo sind ein Finding.
