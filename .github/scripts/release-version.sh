#!/usr/bin/env bash
# Bestimmt und prüft die Versionsnummer JJJJ.KW.N eines Releases (publish.yml, Issue 43).
# Nur Logik, kein Netz und kein Git, damit der Test (ReleaseVersionScriptTest) sie direkt aufrufen kann.
#
# Aufruf: release-version.sh <aktuelle Woche JJJJ.KW> <Datei veröffentlichte Versionen> <Datei Tags ohne v> [<Version>]
# Ohne <Version>: nächste Nummer der Woche, gezählt über veröffentlichte Versionen und Tags.
# Ausgabe: die Version. Fehler: Meldung auf stderr, Exit 1.
set -euo pipefail

week=$1
published=$2
tags=$3
version=${4:-}

fail() {
  echo "$1" >&2
  exit 1
}

if [ -z "$version" ]; then
  n=$(awk -F. -v w="$week" '$1 "." $2 == w && $3 + 1 > m { m = $3 + 1 } END { print m + 0 }' "$published" "$tags")
  version="$week.$n"
fi

[[ "$version" =~ ^[0-9]{4}\.(0[1-9]|[1-4][0-9]|5[0-3])\.(0|[1-9][0-9]?)$ ]] \
  || fail "Version '$version' hat nicht das Format JJJJ.KW.N (KW 01 bis 53, N 0 bis 99)."
[ "$(printf '%s\n%s\n' "${version%.*}" "$week" | sort -V | tail -n 1)" = "$week" ] \
  || fail "Version $version liegt nach der aktuellen Woche $week."
if grep -qxF "$version" "$published"; then
  fail "Version $version ist schon veröffentlicht, sie wird nicht überschrieben."
fi
latest=$(sed '/^$/d' "$published" | sort -V | tail -n 1)
if [ -n "$latest" ] && [ "$(printf '%s\n%s\n' "$latest" "$version" | sort -V | tail -n 1)" != "$version" ]; then
  fail "Version $version ist nicht neuer als die veröffentlichte $latest."
fi
echo "$version"
