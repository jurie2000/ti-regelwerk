#!/usr/bin/env python3
"""PreToolUse-Hook für die Agents des Pflege-Laufs (docs/001-pflege.md, Abschnitt 7).

Aufruf: agent-guard.py <extractor|gegenpruefer|bearbeiter>, Hook-JSON auf stdin.
Exit 0 = erlaubt, Exit 2 = blockiert (Meldung auf stderr geht an den Agent).
Jeder Fehler blockiert (fail-closed). Prüft Bash und Dateizugriffe; Pfade werden aufgelöst (.., Symlinks).
"""
import json
import os
import re
import sys

RUN = r"runs/[A-Za-z0-9][A-Za-z0-9._-]{0,63}"
# Je Profil: lesbare und schreibbare Pfade (Regex auf den Pfad relativ zur Projektwurzel), Bash erlaubt?
PROFILES = {
    "extractor": {
        "read": [r"(?!\.git(/|$)|archive(/|$)).*"],
        "write": [rf"{RUN}/(candidates|coverage)\.yaml"],
        "bash": False,
    },
    "gegenpruefer": {
        "read": [rf"{RUN}/text(/.*)?"],
        "write": [rf"{RUN}/verified\.yaml"],
        "bash": False,
    },
    "bearbeiter": {
        "read": [r"(?!\.git(/|$)|archive(/|$)).*"],
        "write": [r"data/.+", rf"{RUN}/proposal\.md"],
        "bash": True,
    },
}
GRADLE = re.compile(r"^\./gradlew( [A-Za-z0-9_:.=/\-\"' ]*)?$")
# Alles, was Befehle verketten, umleiten oder einbetten kann.
METACHARS = re.compile(r"[;&|<>`$\n\r\\()]")


def deny(msg):
    print(f"agent-guard: {msg}", file=sys.stderr)
    sys.exit(2)


def check_bash(profile, command):
    if not PROFILES[profile]["bash"]:
        deny(f"Bash ist für {profile} nicht erlaubt.")
    command = command.strip()
    if METACHARS.search(command) or not GRADLE.match(command):
        deny("Bash nur als einzelner Aufruf './gradlew …' ohne Verkettung (kein git push, curl, gh, wget …).")


def inside(root, path, patterns):
    real_root = os.path.realpath(root)
    real = os.path.realpath(path if os.path.isabs(path) else os.path.join(root, path))
    if real != real_root and not real.startswith(real_root + os.sep):
        return False
    rel = os.path.relpath(real, real_root)
    return any(re.fullmatch(p, rel) for p in patterns)


def main():
    raw = sys.stdin.read()  # immer zuerst lesen, sonst bekommt der Aufrufer beim Schreiben einen Broken pipe
    if len(sys.argv) != 2 or sys.argv[1] not in PROFILES:
        deny("Profil fehlt oder unbekannt (extractor, gegenpruefer, bearbeiter).")
    profile = sys.argv[1]
    try:
        data = json.loads(raw)
        tool = data["tool_name"]
        args = data.get("tool_input") or {}
        root = os.environ.get("CLAUDE_PROJECT_DIR") or data["cwd"]
    except Exception as e:  # noqa: BLE001 - jeder Fehler blockiert
        deny(f"Eingabe nicht lesbar: {e}")

    if tool == "Bash":
        check_bash(profile, str(args.get("command", "")))
    elif tool in ("Write", "Edit", "NotebookEdit"):
        path = args.get("file_path") or args.get("notebook_path")
        if not path or not inside(root, path, PROFILES[profile]["write"]):
            deny(f"{profile} darf {path or '(kein Pfad)'} nicht schreiben.")
    elif tool in ("Read", "Grep", "Glob"):
        path = args.get("file_path") if tool == "Read" else args.get("path")
        # Grep/Glob ohne Pfad durchsuchen das ganze Projekt: ausdrücklich verlangen.
        if not path or not inside(root, path, PROFILES[profile]["read"]):
            deny(f"{profile} darf {path or '(ohne Pfad)'} nicht lesen bzw. durchsuchen.")
    else:
        deny(f"Werkzeug {tool} ist für {profile} nicht vorgesehen.")
    sys.exit(0)


if __name__ == "__main__":
    main()
