#!/usr/bin/env python3
"""PreToolUse-Hook für die Agents des Pflege-Laufs und für Review und Abnahme. Beschreibung der Profile: .claude/rechte.md.

Aufruf: agent-guard.py <extractor|gegenpruefer|lueckenpruefer|bearbeiter|pruefer|abnahme|reviewer>, Hook-JSON auf stdin.
Im Betrieb: agent-guard.py --nach-agent (aus .claude/settings.json) wählt das Profil nach agent_type (profile_for).
Exit 0 = erlaubt, Exit 2 = blockiert (Meldung auf stderr geht an den Agent).
Jeder Fehler blockiert (fail-closed). Prüft Bash und Dateizugriffe; Pfade werden aufgelöst (.., Symlinks).
"""
import functools
import json
import os
import re
import shlex
import subprocess
import sys
from typing import NamedTuple, Optional

RUN = r"runs/[A-Za-z0-9][A-Za-z0-9._-]{0,63}"
# Je Profil: lesbare und schreibbare Pfade (Regex auf den Pfad relativ zur Projektwurzel), Bash erlaubt?
PROFILES = {
    "extractor": {
        "read": [r"(?!\.git(/|$)|archive(/|$)).*"],
        "write": [rf"{RUN}/(candidates|coverage)\.yaml"],
        "bash": False,
    },
    "gegenpruefer": {
        "read": [rf"{RUN}/text(/.*)?", rf"{RUN}/verify-input\.yaml"],
        "write": [rf"{RUN}/verified\.yaml"],
        "bash": False,
    },
    # Liest Katalogtitel von gematik-Seiten (Prompt-Injection möglich), darum nur die drei Eingaben und eine Ausgabe.
    "lueckenpruefer": {
        "read": [rf"{RUN}/(triage|catalog|selection|selection-review)\.yaml"],
        "write": [rf"{RUN}/selection-review\.yaml"],
        "bash": False,
    },
    "bearbeiter": {
        "read": [r"(?!\.git(/|$)|archive(/|$)).*"],
        "write": [r"data/.+", rf"{RUN}/proposal\.md"],
        "bash": True,
    },
    # Review und Abnahme (Skill review-ablauf, Schritte 2 und 5): nur lesend, kein Bash; Ergebnis geht als Antwort an die Hauptsitzung.
    **{
        name: {"read": [r"(?!\.git(/|$)|archive(/|$)).*"], "write": [], "bash": False}
        for name in ("pruefer", "abnahme")
    },
    # Mitgebrachte Review-Agents (REVIEW_AGENTS, Skill review-ablauf, Schritt 2): nur lesend. Sie lesen fremden PR-Inhalt
    # (Prompt-Injection), darum eng: gradlew nur Tests/Kover offline, git nur lesend per Allowlist, sonst Suche.
    "reviewer": {"read": [r"(?!\.git(/|$)|archive(/|$)).*"], "write": [], "bash": True, "strict_bash": True},
}
# Review-Agents aus der eigenen Pipeline (CONTRIBUTING.md), die per .claude/settings.json (--nach-agent) unter Profil reviewer laufen.
REVIEW_AGENTS = {"test-reviewer", "architecture-reviewer", "instructions-reviewer"}
# Lesepfade außerhalb des Projekts, die Profil reviewer zusätzlich lesen darf (Regeln der Pipeline, nur Read/Grep/Glob).
REVIEWER_EXTRA_READ = [os.path.expanduser("~/.claude/review-pakete")]
# Alles, was Befehle verketten, umleiten oder einbetten kann.
METACHARS = re.compile(r"[;&|<>`$\n\r\\()]")


def deny(msg):
    print(f"agent-guard: {msg}", file=sys.stderr)
    sys.exit(2)


GREP_OPT = re.compile(r"^-[rnilcFEwHhs]+$|^-[ABC][0-9]{1,3}$|^--include=[A-Za-z0-9_.*?\-]+$")
LS_OPT = re.compile(r"^-[la1R]+$")
GLOB_CHARS = re.compile(r"[*?\[\]{}~]")
FIND_TEST = re.compile(r"^(-name|-iname)$")
GIT_READ_SUBCOMMANDS = {"diff", "log", "show", "merge-base", "rev-parse", "blame", "ls-files"}
# Ohne diese Optionen starten diff/log/show/blame über lokale Konfiguration externe Diff- oder textconv-Programme.
GIT_REQUIRED_OPT = {"--no-ext-diff", "--no-textconv"}
GIT_ALLOWED_OPT = GIT_REQUIRED_OPT | {
    "--", "--stat", "--numstat", "--shortstat", "--name-only", "--name-status", "--summary", "--oneline",
    "-p", "--patch", "-s", "--no-patch", "--no-color", "--cached", "--merge-base", "--follow", "--reverse",
    "--first-parent", "--no-merges", "--decorate", "-w", "--ignore-all-space", "-M", "--find-renames",
    "--porcelain", "-n", "-S", "-G", "--abbrev-ref", "--short", "--verify", "--is-ancestor",
}
GIT_ALLOWED_VALUE_OPT = re.compile(
    r"^--(format|pretty|max-count|since|until|author|grep|abbrev|unified|diff-filter)=.+$|^-[SG].+$|^-[0-9]{1,4}$|^-U[0-9]{1,3}$"
)
# Die Shell expandiert nach dem Hook: Brace-, Glob- und Tilde-Expansion könnten gesperrte Optionen erst dann erzeugen.
GIT_SAFE_CHARS = re.compile(r"^[A-Za-z0-9 _./:@^~=,%+\"'-]*$")
GIT_EXPANDING_WORD = re.compile(r"^[~=^]|[=:]~")
GRADLE_STRICT_TASK = re.compile(r"^(:[A-Za-z0-9-]+)*:?(check|test|koverXmlReport|koverHtmlReport|koverVerify)$")
PROJECT_DIR_OPTS = ("-p", "--project-dir")
GRADLE_STRICT_FLAGS = {"--offline", "--console=plain", "-q", "--quiet"}
GRADLE_TEST_FILTER = re.compile(r"^[A-Za-z0-9_.]+$")
BEARBEITER_TASK = re.compile(r"^(check|:tooling:validate:run)$")
BEARBEITER_ARGS = re.compile(r"^--args=[A-Za-z0-9 ./_=-]*$")
# Die Shell expandiert nach dem Hook (Brace, Glob, Tilde, Verlauf): diese Zeichen nur in Anführungszeichen.
SHELL_EXPANDING = frozenset("*?[]{}~!")


def search_path(project, profile, path):
    """Pfad eines Suchbefehls: im Lesebereich, ohne Glob-Zeichen, nie die Projektwurzel selbst (sie enthält archive/ und .git/)."""
    if path.startswith("-") or GLOB_CHARS.search(path):
        deny(f"Ungültiger Pfad im Suchbefehl: {path}")
    base = root_for(project, path)
    if not inside(base, path, PROFILES[profile]["read"]):
        deny(f"{profile} darf {path} nicht durchsuchen.{worktree_hint(project)}")
    full = path if os.path.isabs(path) else os.path.join(base, path)
    if os.path.realpath(full) == os.path.realpath(base):
        deny("Die Projektwurzel darf nicht durchsucht werden (archive/ und .git/ liegen darin); Unterordner angeben.")


def unquoted_expansion(command):
    """True, wenn ein Zeichen außerhalb von Anführungszeichen eine Shell-Expansion auslösen kann.

    Ein Wort mit `=` oder `^` am Anfang gilt ebenso (zsh). Backslash und `$` blockt METACHARS schon vorher.
    """
    quote, word_start = None, True
    for ch in command:
        if quote:
            quote = None if ch == quote else quote
        elif ch in "'\"":
            quote = ch
        elif ch in SHELL_EXPANDING or (word_start and ch in "=^"):
            return True
        word_start = ch == " " and not quote
    return False


def check_search(profile, project, command):
    """Eng begrenzte lesende Suche (grep, ls, find) per Bash für bearbeiter und reviewer."""
    msg = (
        "Erlaubt: einzelner './gradlew …' oder lesende Suche: grep [-rnilcFEwHhs -A/-B/-C<n> --include=<glob>] <Muster> <Pfad>…, "
        "ls [-la1R] <Pfad>…, find <Pfad> [-name|-iname <Muster>] [-type f|d] [-maxdepth <n>]. Keine Verkettung. "
        "Zeichen * ? [ ] { } ~ ! nur in Anführungszeichen, kein Wort mit = oder ^ am Anfang."
    )
    if unquoted_expansion(command):
        deny(msg)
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
            search_path(project, profile, path)
    elif cmd == "ls":
        while rest and rest[0].startswith("-"):
            if not LS_OPT.match(rest[0]):
                deny(f"ls-Option nicht erlaubt: {rest[0]}. {msg}")
            rest = rest[1:]
        if not rest:
            deny(f"ls braucht mindestens einen Pfad. {msg}")
        for path in rest:
            search_path(project, profile, path)
    elif cmd == "find":
        if not rest:
            deny(msg)
        search_path(project, profile, rest[0])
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


def split_or_deny(command):
    try:
        return shlex.split(command)
    except ValueError:
        deny(f"Aufruf nicht lesbar (Anführungszeichen prüfen): {command}")


def split_git_root(project, tokens):
    """(Wurzel, Tokens ohne `-C <Pfad>`). Gibt es Worktrees, ist `-C` Pflicht."""
    if tokens[1:2] != ["-C"]:
        require_root_option(project, "git -C <Pfad> <Unterbefehl> …")
        return project, tokens
    if len(tokens) < 3 or not is_root(project, tokens[2]):
        path = tokens[2] if len(tokens) >= 3 else "(ohne Pfad)"
        deny(f"git nur lesend: -C {path} ist weder Projektwurzel noch Worktree (absoluter Pfad).{worktree_hint(project)}")
    return tokens[2], [tokens[0], *tokens[3:]]


def check_git(profile, project, command):
    """Lesendes git per Allowlist für Zeichen, Unterbefehl, Optionen und Pfade.

    Bewusste Grenze: `git log -p` ohne Pfad zeigt auch Änderungen in archive/; nur Pfade, die der Agent nennt, werden geprüft.
    """
    if not GIT_SAFE_CHARS.match(command):
        deny("git: nur einfache Argumente, keine Shell-Expansion ({ } * ? [ ] ! # $).")
    root, tokens = split_git_root(project, split_or_deny(command))
    if len(tokens) < 2 or tokens[1] not in GIT_READ_SUBCOMMANDS:
        deny(f"git nur lesend: {', '.join(sorted(GIT_READ_SUBCOMMANDS))}; keine Optionen vor dem Unterbefehl außer -C <Projektwurzel oder Worktree>.")
    args = tokens[2:]
    if tokens[1] in ("diff", "log", "show", "blame") and not GIT_REQUIRED_OPT <= set(args):
        deny(f"git {tokens[1]} nur mit --no-ext-diff --no-textconv.")
    for t in args:
        if GIT_EXPANDING_WORD.search(t):
            deny(f"git-Argument nicht erlaubt (Shell-Expansion): {t}")
        if t.startswith("-"):
            if t not in GIT_ALLOWED_OPT and not GIT_ALLOWED_VALUE_OPT.match(t):
                deny(f"git-Option nicht erlaubt: {t}")
            continue
        path = t.split(":", 1)[1] if ":" in t else t  # <rev>:<pfad>
        if t.startswith(":") or os.path.isabs(path) or not inside(root, path, PROFILES[profile]["read"]):
            deny(f"git-Pfad außerhalb des Lesebereichs: {t}")


def strip_project_dir(profile, project, args):
    """Prüft und entfernt jedes `-p <Pfad>` (nur Projektwurzel oder Worktree, absolut).

    Gibt es Worktrees, ist die Option Pflicht: Die Sitzung läuft im Haupt-Checkout, der Pflege-Lauf im Worktree.
    """
    remaining, found = [], False
    while args:
        if args[0] not in PROJECT_DIR_OPTS:
            remaining.append(args[0])
            args = args[1:]
            continue
        path = args[1] if len(args) > 1 else None
        if path is None or not is_root(project, path):
            deny(
                f"gradlew-Argument nicht erlaubt: {args[0]} {path or '(ohne Pfad)'}. {profile}: nur Projektwurzel oder "
                f"Worktree des Projekts (absoluter Pfad).{worktree_hint(project)}"
            )
        args, found = args[2:], True
    if not found:
        require_root_option(project, "./gradlew … -p <Pfad>")
    return remaining


def check_gradle_strict(project, command):
    """Nur Tests und Kover, offline; keine Init-Skripte, fremden Projekte oder Properties."""
    tokens = split_or_deny(command)
    if tokens[0] != "./gradlew" or "--offline" not in tokens:
        deny("gradlew nur als './gradlew <check|test|kover…> --offline'.")
    rest = strip_project_dir("reviewer", project, tokens[1:])
    while rest:
        if rest[0] == "--tests" and len(rest) >= 2 and GRADLE_TEST_FILTER.match(rest[1]):
            rest = rest[2:]
        elif rest[0] in GRADLE_STRICT_FLAGS or GRADLE_STRICT_TASK.match(rest[0]):
            rest = rest[1:]
        else:
            deny(f"gradlew-Argument nicht erlaubt: {rest[0]}")


def check_gradle_bearbeiter(project, command):
    """Nur check und Validator, offline: kein :tooling:sync:run (pr, sources-check), keine Init-Skripte, fremden Projekte."""
    tokens = split_or_deny(command)
    if "--offline" not in tokens:
        deny("bearbeiter: gradlew nur mit --offline, z. B. './gradlew check --offline'.")
    for t in strip_project_dir("bearbeiter", project, tokens[1:]):
        if not (t in GRADLE_STRICT_FLAGS or BEARBEITER_TASK.match(t) or BEARBEITER_ARGS.match(t)):
            deny(f"gradlew-Argument nicht erlaubt: {t}. Erlaubt: check, :tooling:validate:run [--args=…], --offline, -p <Worktree>, -q, --console=plain.")


def check_bash(profile, project, command):
    if not PROFILES[profile]["bash"]:
        deny(f"Bash ist für {profile} nicht erlaubt.")
    command = command.strip()
    if METACHARS.search(command):
        deny("Bash nur als einzelner Aufruf ohne Verkettung, Umleitung oder Einbettung (kein git push, curl, gh, wget …).")
    strict = PROFILES[profile].get("strict_bash")
    first = command.split(" ", 1)[0]
    if first == "./gradlew":
        return check_gradle_strict(project, command) if strict else check_gradle_bearbeiter(project, command)
    if first == "git" and strict:
        return check_git(profile, project, command)
    check_search(profile, project, command)


def inside(root, path, patterns):
    real_root = os.path.realpath(root)
    real = os.path.realpath(path if os.path.isabs(path) else os.path.join(root, path))
    if real != real_root and not real.startswith(real_root + os.sep):
        return False
    rel = os.path.relpath(real, real_root)
    return any(re.fullmatch(p, rel) for p in patterns)


class WorktreeList(NamedTuple):
    roots: tuple
    error: Optional[str]


@functools.lru_cache(maxsize=None)
def git_worktrees(project):
    """Wurzeln der vorhandenen Git-Worktrees oder der Fehlertext. Je Hook-Aufruf nur einmal gelesen."""
    try:
        out = subprocess.run(
            ["git", "-C", project, "worktree", "list", "--porcelain"],
            capture_output=True, text=True, timeout=10, check=True,
        ).stdout
    except subprocess.CalledProcessError as e:
        lines = (e.stderr or "").strip().splitlines()
        detail = f"Exit {e.returncode}: {lines[0][:200] if lines else 'ohne Meldung'}"
        return WorktreeList((), f"'git worktree list' fehlgeschlagen ({detail})")
    except Exception as e:  # noqa: BLE001 - ohne Liste gilt nur die Projektwurzel, die Meldung nennt die Ursache
        return WorktreeList((), f"'git worktree list' fehlgeschlagen ({type(e).__name__}: {str(e)[:200]})")
    roots = (os.path.realpath(line[9:]) for line in out.splitlines() if line.startswith("worktree "))
    return WorktreeList(tuple(r for r in roots if os.path.isdir(r)), None)


def other_worktrees(project):
    return [w for w in git_worktrees(project).roots if w != os.path.realpath(project)]


def worktree_hint(project):
    error = git_worktrees(project).error
    return f" Hinweis: {error}; Worktrees sind deshalb nicht bekannt." if error else ""


def is_root(project, path):
    return os.path.isabs(path) and os.path.realpath(path) in {os.path.realpath(project), *git_worktrees(project).roots}


def require_absolute(project, path):
    """Gibt es Worktrees (oder ist das unbekannt), läse ein relativer Pfad still den Haupt-Checkout."""
    if os.path.isabs(path):
        return
    others = other_worktrees(project)
    if others:
        expected = " oder ".join(os.path.normpath(os.path.join(r, path)) for r in [*others, os.path.realpath(project)])
        deny(f"Relativer Pfad {path} ist bei vorhandenen Worktrees nicht eindeutig. Absolut angeben: {expected}")
    if git_worktrees(project).error:
        deny(f"Relativer Pfad {path} nicht prüfbar.{worktree_hint(project)} Absoluten Pfad angeben.")


def require_root_option(project, form):
    """Ein Aufruf ohne Angabe des Stands liefe im Haupt-Checkout."""
    if git_worktrees(project).error:
        deny(f"Worktrees nicht prüfbar.{worktree_hint(project)} Den Stand nennen: {form} mit {os.path.realpath(project)}.")
    others = other_worktrees(project)
    if others:
        roots = " oder ".join([*others, os.path.realpath(project)])
        deny(f"Bei vorhandenen Worktrees den Stand nennen: {form} mit {roots}.")


def pick_root(project, hint):
    """Projektwurzel oder der Worktree, der `hint` enthält; bei verschachtelten der innerste."""
    if hint:
        real = os.path.realpath(hint if os.path.isabs(hint) else os.path.join(project, hint))
        matches = [w for w in git_worktrees(project).roots if real == w or real.startswith(w + os.sep)]
        if matches:
            return max(matches, key=len)
    return project


def root_for(project, path):
    """Wurzel, gegen die `path` geprüft wird; erzwingt vorher den absoluten Pfad."""
    if path:
        require_absolute(project, path)
    return pick_root(project, path)


def main():
    raw = sys.stdin.read()  # immer zuerst lesen, sonst bekommt der Aufrufer beim Schreiben einen Broken pipe
    by_agent = sys.argv[1:] == ["--nach-agent"]
    if not by_agent and (len(sys.argv) != 2 or sys.argv[1] not in PROFILES):
        deny(f"Profil fehlt oder unbekannt ({', '.join(PROFILES)}) bzw. --nach-agent.")
    try:
        data = json.loads(raw)
        root = os.environ.get("CLAUDE_PROJECT_DIR") or data["cwd"]
        if by_agent:
            profile = profile_for(root, data.get("agent_type"))
            if profile is None:
                sys.exit(0)
        else:
            profile = sys.argv[1]
        tool = data["tool_name"]
        args = data.get("tool_input") or {}
    except Exception as e:  # noqa: BLE001 - jeder Fehler blockiert
        deny(f"Eingabe nicht lesbar: {e}")

    try:
        check_tool(profile, root, tool, args)
    except Exception as e:  # noqa: BLE001 - nur Exit 2 sperrt, ein Traceback (Exit 1) täte es nicht
        deny(f"Prüfung fehlgeschlagen: {type(e).__name__}: {str(e)[:200]}")
    sys.exit(0)


def profile_for(project, agent):
    """Profil zum agent_type; None = nicht prüfen. Ein Repo-Agent ohne Profil wird gesperrt."""
    if not agent:
        return None  # Hauptsitzung
    if agent in REVIEW_AGENTS:
        return "reviewer"
    if agent in PROFILES and agent != "reviewer":
        return agent
    if os.path.isfile(os.path.join(project, ".claude", "agents", f"{agent}.md")):
        deny(f"Agent {agent} hat kein Profil in agent-guard.py.")
    return None


def check_tool(profile, project, tool, args):
    if tool == "Bash":
        check_bash(profile, project, str(args.get("command", "")))
    elif tool in ("Write", "Edit", "NotebookEdit"):
        path = args.get("file_path") or args.get("notebook_path")
        base = root_for(project, path)
        if not path or not inside(base, path, PROFILES[profile]["write"]):
            deny(f"{profile} darf {path or '(kein Pfad)'} nicht schreiben.{worktree_hint(project)}")
    elif tool in ("Read", "Grep", "Glob"):
        path = args.get("file_path") if tool == "Read" else args.get("path")
        if profile == "reviewer" and in_extra_read(path):
            check_glob_pattern(tool, args)
            return
        base = root_for(project, path)
        # Grep/Glob ohne Pfad durchsuchen das ganze Projekt: ausdrücklich verlangen.
        if not path or not inside(base, path, PROFILES[profile]["read"]):
            deny(f"{profile} darf {path or '(ohne Pfad)'} nicht lesen bzw. durchsuchen.{worktree_hint(project)}")
        if tool != "Read" and os.path.realpath(os.path.join(base, path)) == os.path.realpath(base):
            deny("Die Projektwurzel darf nicht durchsucht werden (archive/ und .git/ liegen darin); Unterordner angeben.")
        check_glob_pattern(tool, args)
    else:
        deny(f"Werkzeug {tool} ist für {profile} nicht vorgesehen.")


def check_glob_pattern(tool, args):
    pattern = str(args.get("pattern", "")) if tool == "Glob" else ""
    if pattern.startswith("/") or ".." in pattern.split("/"):
        deny(f"Glob-Muster darf den Pfad nicht verlassen: {pattern}")


def in_extra_read(path):
    """True, wenn `path` (absolut oder mit ~) aufgelöst in einem Ordner aus REVIEWER_EXTRA_READ liegt."""
    if not path:
        return False
    expanded = os.path.expanduser(path)
    if not os.path.isabs(expanded):
        return False
    real = os.path.realpath(expanded)
    for extra in REVIEWER_EXTRA_READ:
        root = os.path.realpath(extra)
        if real == root or real.startswith(root + os.sep):
            return True
    return False


if __name__ == "__main__":
    main()
