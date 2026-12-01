#!/usr/bin/env python3
"""PreToolUse-Hook für die Agents des Pflege-Laufs (docs/001-pflege.md, Abschnitt 7) und für Review und Abnahme (docs/002-review.md).

Aufruf: agent-guard.py <extractor|gegenpruefer|bearbeiter|pruefer|nachpruefer|abnahme|reviewer>, Hook-JSON auf stdin.
Exit 0 = erlaubt, Exit 2 = blockiert (Meldung auf stderr geht an den Agent).
Jeder Fehler blockiert (fail-closed). Prüft Bash und Dateizugriffe; Pfade werden aufgelöst (.., Symlinks).
"""
import json
import os
import re
import shlex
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
    # Review und Abnahme (docs/002-review.md, 3.2 bis 3.5): nur lesend, kein Bash; Ergebnis geht als Antwort an die Hauptsitzung.
    **{
        name: {"read": [r"(?!\.git(/|$)|archive(/|$)).*"], "write": [], "bash": False}
        for name in ("pruefer", "nachpruefer", "abnahme")
    },
    # Fach-Review-Agents aus /pr-review (docs/002-review.md, 4.1): nur lesend; Bash für ./gradlew, Suche und lesendes git.
    "reviewer": {"read": [r"(?!\.git(/|$)|archive(/|$)).*"], "write": [], "bash": True, "git": True},
}
GRADLE = re.compile(r"^\./gradlew( [A-Za-z0-9_:.=/\-\"' ]*)?$")
# Alles, was Befehle verketten, umleiten oder einbetten kann.
METACHARS = re.compile(r"[;&|<>`$\n\r\\()]")


def deny(msg):
    print(f"agent-guard: {msg}", file=sys.stderr)
    sys.exit(2)


GREP_OPT = re.compile(r"^-[rnilcFEwHhs]+$|^-[ABC][0-9]{1,3}$|^--include=[A-Za-z0-9_.*?\-]+$")
LS_OPT = re.compile(r"^-[la1R]+$")
GLOB_CHARS = re.compile(r"[*?\[\]{}~]")
FIND_TEST = re.compile(r"^(-name|-iname)$")
GIT_READ = {"diff", "log", "show", "merge-base", "status", "rev-parse", "blame", "ls-files"}
# Optionen, mit denen auch lesende git-Befehle schreiben oder fremde Programme starten.
GIT_DENY = re.compile(r"^--(output|ext-diff|textconv|exec|upload-pack)(=|$)|^-o$")


def search_path(root, profile, path):
    """Pfad eines Suchbefehls: im Lesebereich, ohne Glob-Zeichen, nie die Projektwurzel selbst (sie enthält archive/ und .git/)."""
    if path.startswith("-") or GLOB_CHARS.search(path):
        deny(f"Ungültiger Pfad im Suchbefehl: {path}")
    if not inside(root, path, PROFILES[profile]["read"]):
        deny(f"{profile} darf {path} nicht durchsuchen.")
    full = path if os.path.isabs(path) else os.path.join(root, path)
    if os.path.realpath(full) == os.path.realpath(root):
        deny("Die Projektwurzel darf nicht durchsucht werden (archive/ und .git/ liegen darin); Unterordner angeben.")


def check_search(profile, root, command):
    """Eng begrenzte lesende Suche (grep, ls, find) für den bearbeiter, der kein Glob und Grep angeboten bekommt."""
    msg = (
        "Erlaubt: einzelner './gradlew …' oder lesende Suche: grep [-rnilcFEwHhs -A/-B/-C<n> --include=<glob>] <Muster> <Pfad>…, "
        "ls [-la1R] <Pfad>…, find <Pfad> [-name|-iname <Muster>] [-type f|d] [-maxdepth <n>]. Keine Verkettung."
    )
    try:
        tokens = shlex.split(command)
    except ValueError:
        deny(msg)
    if not tokens:
        deny(msg)
    cmd, rest = tokens[0], tokens[1:]
    if cmd == "grep":
        while rest and rest[0].startswith("-"):
            if not GREP_OPT.match(rest[0]):
                deny(f"grep-Option nicht erlaubt: {rest[0]}. {msg}")
            rest = rest[1:]
        if len(rest) < 2:
            deny(f"grep braucht ein Muster und mindestens einen Pfad. {msg}")
        for path in rest[1:]:
            search_path(root, profile, path)
    elif cmd == "ls":
        while rest and rest[0].startswith("-"):
            if not LS_OPT.match(rest[0]):
                deny(f"ls-Option nicht erlaubt: {rest[0]}. {msg}")
            rest = rest[1:]
        if not rest:
            deny(f"ls braucht mindestens einen Pfad. {msg}")
        for path in rest:
            search_path(root, profile, path)
    elif cmd == "find":
        if not rest:
            deny(msg)
        search_path(root, profile, rest[0])
        tail = rest[1:]
        while tail:
            if FIND_TEST.match(tail[0]) and len(tail) >= 2 and not tail[1].startswith("-"):
                tail = tail[2:]
            elif tail[0] == "-type" and len(tail) >= 2 and tail[1] in ("f", "d"):
                tail = tail[2:]
            elif tail[0] == "-maxdepth" and len(tail) >= 2 and re.fullmatch(r"[0-9]", tail[1]):
                tail = tail[2:]
            else:
                deny(f"find-Ausdruck nicht erlaubt: {tail[0]}. {msg}")
    else:
        deny(msg)


def check_git(tokens):
    """Nur lesende git-Unterbefehle, keine Optionen vor dem Unterbefehl (-c, -C, --git-dir …)."""
    if len(tokens) < 2 or tokens[1] not in GIT_READ:
        deny(f"git nur lesend: {', '.join(sorted(GIT_READ))}; keine Optionen vor dem Unterbefehl.")
    for t in tokens[2:]:
        if GIT_DENY.match(t):
            deny(f"git-Option nicht erlaubt: {t}")


def check_bash(profile, root, command):
    if not PROFILES[profile]["bash"]:
        deny(f"Bash ist für {profile} nicht erlaubt.")
    command = command.strip()
    if METACHARS.search(command):
        deny("Bash nur als einzelner Aufruf ohne Verkettung, Umleitung oder Einbettung (kein git push, curl, gh, wget …).")
    if GRADLE.match(command):
        return
    if PROFILES[profile].get("git") and command.startswith("git "):
        try:
            check_git(shlex.split(command))
        except ValueError:
            deny("git-Aufruf nicht lesbar.")
        return
    check_search(profile, root, command)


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
        deny(f"Profil fehlt oder unbekannt ({', '.join(PROFILES)}).")
    profile = sys.argv[1]
    try:
        data = json.loads(raw)
        tool = data["tool_name"]
        args = data.get("tool_input") or {}
        root = os.environ.get("CLAUDE_PROJECT_DIR") or data["cwd"]
    except Exception as e:  # noqa: BLE001 - jeder Fehler blockiert
        deny(f"Eingabe nicht lesbar: {e}")

    if tool == "Bash":
        check_bash(profile, root, str(args.get("command", "")))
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
