# TypeScript (ATS)

## ATS-01 Importgrenzen technisch erzwungen
Erlaubte Abhängigkeiten zwischen Ordnern bzw. Features sind per Werkzeug festgelegt: `eslint-plugin-boundaries`, `import/no-restricted-paths` oder `dependency-cruiser`. Pfad-Aliase (`@/features/...`) statt tiefer relativer Pfade über Grenzen.

## ATS-02 Keine zirkulären Importe auf Modulebene
Zwischen Features, Paketen und Schichten keine Zyklen (prüfbar mit `madge --circular` oder dependency-cruiser). Zyklen innerhalb einer Datei-Gruppe gehören zu T-06 im Clean-Code-Skill.

## ATS-03 Monorepo-Paketgrenzen
Workspace-Pakete nutzen einander nur über ihre öffentlichen Einstiegspunkte (`exports` in `package.json`), nicht über `src/`-Pfade. TypeScript Project References oder Nx/Turborepo-Grenzen, wo vorhanden, konsequent genutzt.

## ATS-04 Gemeinsame Verträge aus einer Quelle
API-Typen zwischen Frontend und Backend stammen aus einer Quelle (aus OpenAPI generiert oder gemeinsames Vertragspaket), statt doppelt gepflegt.

## ATS-05 Fachlogik frameworkunabhängig
Fachregeln liegen in reinen TypeScript-Modulen ohne React-, Router- oder HTTP-Abhängigkeit, damit sie wiederverwendbar und isoliert testbar sind.
