#!/usr/bin/env python3
"""Summarize the IDE logs of a Hyperskill Academy bug report.

Input: idea.log files (idea.1.log ... included), log directories, or the zip from
Help | Collect Logs and Diagnostic Data. A zip is read in place, never extracted.

Output (Markdown, every line redacted: home directories, e-mails, tokens):
  - one block per IDE session: product build, OS, JRE, plugin version, related plugins;
  - the plugin's errors grouped by signature, with counts, times, plugin frames, root cause, Last Action;
  - the plugin's own warnings; freeze dumps and whether the plugin is on the EDT stack;
  - known issues whose log signature occurs (ids explained in reference/known-issues.md).

Usage:
  parse_idea_log.py <file|dir|zip>... [--json OUT]
  parse_idea_log.py <file|dir|zip>... --around "2026-11-20 10:15" [--window 3]   # raw lines around a moment

Standard library only.
"""

import argparse
import io
import json
import re
import sys
import zipfile
from collections import Counter, OrderedDict
from datetime import datetime, timedelta
from pathlib import Path, PurePosixPath

PLUGIN_NAME = "Hyperskill Academy"
PLUGIN_PACKAGE = "org.hyperskill.academy"
# Other plugins whose version matters when reading a failure.
RELATED_PLUGINS = ("JetBrains Academy", "Python", "Python Community Edition", "Go", "Rust", "PHP", "Scala",
                   "Kotlin", "Java", "Gradle", "JavaScript and TypeScript", "C/C++", "Database Tools and SQL")

LINE = re.compile(r"^(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d,\d{3}) \[\s*(\d+)\]\s+(\w+) - (\S+) - ?(.*)$")
LOG_NAME = re.compile(r"(^|/)idea(\.(\d+))?\.log$")
FREEZE_DIR = re.compile(r"(^|/)(threadDumps-freeze-[^/]+)/")
TRAILERS = ("Plugin to blame:", "Last Action:", "JDK:", "OS:")
EXCEPTION = re.compile(r"^([\w$.]+(?:Exception|Error|Throwable|Failure))(?::|\s|$)")
PLUGIN_FRAME = re.compile(r"^\s*at (" + re.escape(PLUGIN_PACKAGE) + r"[\w$.]*)\(([^)]*)\)")
PLUGIN_CATEGORY = re.compile(r"^#(o\.h\.a\.|org\.hyperskill\.academy)")

# (id, pattern, title). The id is a heading in reference/known-issues.md with the cause, fix and workaround.
KNOWN_ISSUES = [
    ("lost-topics", r"Skipping save of section 'Topics': its children were not fully resolved",
     "Topics vanish from the course tree after restart"),
    ("theory-step-title", r"Can't get theory step title for",
     "Topic folder named after a problem: no theory step among the topic's steps"),
    ("settings-reset-on-focus", r"resetUnmodifiedOnWindowFocus: resetting",
     "Settings page reset when its window regained focus (logout after login)"),
    ("java-debugger-module", r"ClassNotFoundException: com\.intellij\.(debugger|execution)\.",
     "Java debugger/execution classes not visible to the AI debugger module"),
    ("ai-debugger-click", r"Can't find test text for|An error occurred in the ai debugging session",
     "Learner clicked the AI debugger banner after a failed check"),
    ("go-impl-module", r"ClassNotFoundException: com\.goide\.",
     "Go plugin classes not visible to hs-Go on 2026.3+"),
    ("learn-ide-module", r"ClassNotFoundException: com\.intellij\.openapi\.wm\.impl\.welcomeScreen\.learnIde\.",
     "Browse Courses fails on 2027.1: CourseInfo moved to its own module"),
    ("python-eel-api", r"\"eelApi\" is null|eelApi.{0,40}null",
     "System Python detection crashed on 2026.3 (eelApi default removed)"),
    ("python-no-interpreters", r"SystemPythonService (is not available|found 0 interpreters)",
     "No system Python interpreter detected"),
    ("python-sdk-additional-data", r"doesn't have an additional data: it was created by buggy code",
     "Browsed Python interpreter created without PythonSdkAdditionalData"),
    ("edt-in-write-action", r"Access is allowed from Event Dispatch Thread \(EDT\) only[\s\S]{0,3000}" + re.escape(PLUGIN_PACKAGE),
     "EDT-only platform call from a background write action (2026.2+ threading)"),
    ("jdk-corrupt", r"sdk\.java\.corrupt\.error|The selected directory is not a valid home for JDK",
     "The platform rejected a JDK home while adding an SDK"),
    ("plugin-not-loaded", r"(?i)plugin '(" + re.escape(PLUGIN_NAME) + r"|JetBrains Academy)'[^\n]{0,300}"
                          r"(not installed|requires|incompatible|not compatible|disabled|not loaded)",
     "The IDE did not load the plugin (or the one it conflicts with)"),
]
KNOWN_ISSUES = [(kid, re.compile(p), title) for kid, p, title in KNOWN_ISSUES]


# ---------------------------------------------------------------------------------------------- redaction

REDACTIONS = [
    (re.compile(r"([A-Za-z]:[\\/]+Users[\\/]+)[^\\/\s\"']+", re.I), r"\1<user>"),
    (re.compile(r"(/Users/|/home/)[^/\s\"']+"), r"\1<user>"),
    (re.compile(r"[\w.+-]+@[\w-]+(\.[\w-]+)+"), "<email>"),
    (re.compile(r"eyJ[\w-]{8,}\.[\w-]{8,}\.[\w-]{8,}"), "<jwt>"),
    (re.compile(r"(?i)\b(token|secret|password|passwd|authorization|bearer|access_token|refresh_token|api[_-]?key)"
                r"([\"']?\s*[:=]\s*[\"']?|\s+)([^\s\"',;&]{6,})"), r"\1\2<redacted>"),
    (re.compile(r"(?i)(user(name)?[=:]\s*)[^\s,;]+"), r"\1<user>"),
]


def redact(text):
    for pattern, replacement in REDACTIONS:
        text = pattern.sub(replacement, text)
    return text


# ---------------------------------------------------------------------------------------------- reading

def log_order(name):
    """idea.3.log (oldest) ... idea.1.log, idea.log (newest)."""
    match = LOG_NAME.search(name)
    number = int(match.group(3)) if match and match.group(3) else 0
    return -number


def read_sources(paths):
    """Returns (logs: list of (name, text)), (freezes: dict dump-dir -> list of (file name, text))."""
    logs, freezes = [], OrderedDict()

    def add(name, data):
        posix = name.replace("\\", "/")
        freeze = FREEZE_DIR.search(posix)
        if freeze:
            if posix.endswith(".txt"):
                freezes.setdefault(freeze.group(2), []).append((PurePosixPath(posix).name, data()))
        elif LOG_NAME.search(posix):
            logs.append((posix, data()))

    for raw in paths:
        path = Path(raw)
        if path.is_file() and zipfile.is_zipfile(path):
            with zipfile.ZipFile(path) as archive:
                for info in archive.infolist():
                    if not info.is_dir():
                        add(info.filename, lambda i=info: archive.read(i).decode("utf-8", errors="replace"))
        elif path.is_dir():
            for file in sorted(path.rglob("*")):
                if file.is_file():
                    add(str(file.relative_to(path)), lambda f=file: f.read_text(encoding="utf-8", errors="replace"))
        elif path.is_file():
            logs.append((path.name, path.read_text(encoding="utf-8", errors="replace")))
        else:
            sys.exit(f"Not found: {raw}")
    logs.sort(key=lambda item: (str(PurePosixPath(item[0]).parent), log_order(item[0])))
    return logs, freezes


def parse_entries(text, source):
    entries = []
    for line in text.splitlines():
        match = LINE.match(line)
        if match:
            ts, _, level, category, message = match.groups()
            entries.append({"ts": ts, "level": level, "category": category, "message": message,
                            "extra": [], "source": source})
        elif entries:
            entries[-1]["extra"].append(line)
    return entries


def parse_time(value):
    for fmt in ("%Y-%m-%d %H:%M:%S,%f", "%Y-%m-%d %H:%M:%S", "%Y-%m-%d %H:%M"):
        try:
            return datetime.strptime(value, fmt)
        except ValueError:
            pass
    raise SystemExit(f"Can't read the time {value!r}: use 'YYYY-MM-DD HH:MM[:SS]'")


# ---------------------------------------------------------------------------------------------- analysis

def plugin_list(message):
    if ":" not in message:
        return {}
    # 2026.2: `Name (version)`; 2026.3+: `Name (id, version)`.
    return {name.strip(): version.split(", ")[-1]
            for name, version in re.findall(r"([^,(]+?) \(([^)]*)\)(?=,|$)", message.split(":", 1)[1])}


def sessions_of(entries):
    sessions = []
    current = None
    for entry in entries:
        message = entry["message"]
        if "IDE STARTED" in message or current is None:
            current = {"started": entry["ts"], "source": entry["source"], "ide": None, "os": None, "jre": None,
                       "plugin_version": None, "related_plugins": {}, "errors": 0}
            sessions.append(current)
            if "IDE STARTED" in message:
                continue
        if message.startswith("IDE: ") and not current["ide"]:
            current["ide"] = message[5:]
        elif message.startswith("OS: ") and not current["os"]:
            current["os"] = message[4:]
        elif message.startswith("JRE: ") and not current["jre"]:
            current["jre"] = message[5:]
        elif message.startswith("Loaded custom plugins:") or message.startswith("Loaded bundled plugins:"):
            plugins = plugin_list(message)
            if PLUGIN_NAME in plugins:
                current["plugin_version"] = plugins[PLUGIN_NAME]
            for name in RELATED_PLUGINS:
                if name in plugins:
                    current["related_plugins"][name] = plugins[name]
        entry["session"] = len(sessions)
    return sessions


def errors_of(entries):
    """Error entries with their reporter trailer lines (Plugin to blame, Last Action, ...) folded in."""
    errors = []
    for entry in entries:
        if entry["level"] not in ("ERROR", "SEVERE"):
            continue
        message = entry["message"]
        is_trailer = message.startswith(TRAILERS) or re.match(r".* Build #[A-Z]{2}-\d", message)
        if errors and is_trailer and errors[-1]["ts"][:19] == entry["ts"][:19] and errors[-1]["category"] == entry["category"]:
            errors[-1]["trailers"].append(message)
            continue
        errors.append({**entry, "trailers": []})
    return errors


def normalized_message(text):
    """A message without the parts that differ between occurrences: numbers, paths, quoted names."""
    text = re.sub(r"([A-Za-z]:)?[\\/][^\s'\"]+", "<path>", redact(text))
    return re.sub(r"\d+", "N", text).strip()[:80]


def signature(error):
    lines = [error["message"], *error["extra"]]
    exception = next((m.group(1) for m in map(EXCEPTION.match, (l.strip() for l in lines)) if m), None)
    causes = [l.strip()[len("Caused by: "):] for l in lines if l.strip().startswith("Caused by: ")]
    root = EXCEPTION.match(causes[-1]).group(1) if causes and EXCEPTION.match(causes[-1]) else None
    frames = [m for m in map(PLUGIN_FRAME.match, lines) if m]
    if frames:
        where = f"at {frames[0].group(1)}"
    else:
        # No plugin frame (e.g. an extension that failed to load): the plugin class the message names, else the message.
        named = re.search(re.escape(PLUGIN_PACKAGE) + r"[\w$.]*", "\n".join([error["message"], *causes]))
        where = f"names {named.group(0)}" if named else f"\"{normalized_message(error['message'])}\""
    key = f"{exception or '-'} | root {root or '-'} | {where}"
    return key, exception, causes[-1] if causes else None, frames


def excerpt_of(error, limit=40):
    """The message, the head of the trace, every Caused by with two frames, and the plugin's frames."""
    lines = error["extra"]
    keep = set(range(min(6, len(lines))))
    for index, line in enumerate(lines):
        stripped = line.strip()
        if stripped.startswith("Caused by: "):
            keep.update(range(index, min(index + 3, len(lines))))
        elif PLUGIN_PACKAGE in stripped:
            keep.add(index)
    out, previous = [error["message"]], -1
    for index in sorted(keep)[:limit]:
        if index != previous + 1:
            out.append("\t...")
        line = lines[index]
        out.append(line if len(line) <= 400 else line[:400] + " ...")
        previous = index
    return "\n".join(out)


def is_plugin_error(error):
    text = "\n".join([error["message"], *error["extra"], *error["trailers"]])
    return (f"Plugin to blame: {PLUGIN_NAME}" in text or PLUGIN_PACKAGE in text or f"'{PLUGIN_NAME}' (" in text
            or bool(PLUGIN_CATEGORY.match(error["category"])))


def group_errors(errors):
    groups = OrderedDict()
    for error in errors:
        key, exception, root, frames = signature(error)
        group = groups.setdefault(key, {
            "signature": key, "count": 0, "first": error["ts"], "last": error["ts"], "sessions": set(),
            "message": error["message"], "root_cause": root, "frames": [], "last_actions": Counter(),
            "blamed": None, "excerpt": excerpt_of(error),
        })
        group["count"] += 1
        group["last"] = error["ts"]
        group["sessions"].add(error.get("session"))
        for frame in frames:
            text = f"{frame.group(1)}({frame.group(2)})"
            if text not in group["frames"] and len(group["frames"]) < 6:
                group["frames"].append(text)
        for trailer in error["trailers"]:
            if trailer.startswith("Last Action:") and trailer[12:].strip():
                group["last_actions"][trailer[12:].strip()] += 1
            if trailer.startswith("Plugin to blame:"):
                group["blamed"] = trailer[16:].strip()
    return list(groups.values())


def plugin_warnings(entries):
    warnings = Counter()
    info = Counter()
    for entry in entries:
        if not PLUGIN_CATEGORY.match(entry["category"]):
            continue
        if entry["level"] == "WARN":
            warnings[(entry["category"], normalized_message(entry["message"]))] += 1
        else:
            info[entry["category"]] += 1
    return warnings, info


def freeze_summary(freezes):
    result = []
    for name, files in freezes.items():
        files.sort()
        text = files[0][1] if files else ""
        edt = re.search(r'^"AWT-EventQueue[^\n]*\n((?:[^\n]+\n){1,40})', text, re.M)
        stack = edt.group(1).splitlines() if edt else []
        frames = [l.strip() for l in stack if l.strip().startswith("at ")][:15]
        result.append({"dump": name, "files": len(files), "edt_top": frames,
                       "plugin_on_edt": any(PLUGIN_PACKAGE in f for f in frames)})
    return result


def known_issues(texts):
    hits = []
    for kid, pattern, title in KNOWN_ISSUES:
        count, first = 0, None
        for name, text in texts:
            for match in pattern.finditer(text):
                count += 1
                if first is None:
                    line_start = text.rfind("\n", 0, match.start()) + 1
                    line_end = text.find("\n", match.start())
                    first = f"{name}: {text[line_start:line_end if line_end > 0 else None][:300]}"
        if count:
            hits.append({"id": kid, "title": title, "count": count, "first": first})
    return hits


# ---------------------------------------------------------------------------------------------- output

def render(sessions, plugin_groups, other_errors, warnings, info, freezes, hits, conflicts):
    out = ["# Log summary", ""]
    out += ["## Sessions", "", "| # | started | IDE | OS | plugin | related plugins | errors (plugin) |",
            "|---|---|---|---|---|---|---|"]
    for number, s in enumerate(sessions, 1):
        related = ", ".join(f"{k} {v}" for k, v in s["related_plugins"].items()) or "-"
        out.append(f"| {number} | {s['started']} | {s['ide'] or '?'} | {s['os'] or '?'} | "
                   f"{s['plugin_version'] or '**not loaded**'} | {related} | {s['errors']} |")
    out.append("")
    if conflicts:
        out += [f"**Conflict:** {', '.join(conflicts)} loaded together with {PLUGIN_NAME}.", ""]

    out += ["## Known issues", ""]
    out += [f"- `{h['id']}` ({h['count']}x): {h['title']}. First: `{h['first']}`" for h in hits] or ["None matched."]
    out.append("")

    out += [f"## Plugin errors ({sum(g['count'] for g in plugin_groups)} in {len(plugin_groups)} groups)", ""]
    for number, g in enumerate(sorted(plugin_groups, key=lambda g: -g["count"]), 1):
        sessions = ", ".join(str(s) for s in sorted(x for x in g["sessions"] if x))
        out.append(f"### {number}. {g['signature']}")
        out.append(f"- {g['count']}x, {g['first']} .. {g['last']}, sessions {sessions or '-'}"
                   + (f", blamed: {g['blamed']}" if g["blamed"] else ""))
        if g["last_actions"]:
            out.append("- last actions: " + ", ".join(f"{a} ({c})" for a, c in g["last_actions"].most_common(5)))
        if g["root_cause"]:
            out.append(f"- root cause: `{g['root_cause'][:300]}`")
        if g["frames"]:
            out.append("- plugin frames: " + ", ".join(f"`{f}`" for f in g["frames"]))
        out += ["", "```", g["excerpt"][:2500], "```", ""]

    if other_errors:
        out += [f"## Other errors ({sum(g['count'] for g in other_errors)} in {len(other_errors)} groups, not the plugin's)", ""]
        for g in sorted(other_errors, key=lambda g: -g["count"])[:15]:
            out.append(f"- {g['count']}x `{g['signature'][:200]}` (first {g['first']})")
        out.append("")

    out += ["## Plugin warnings", ""]
    out += [f"- {c}x `{cat}`: {msg}" for (cat, msg), c in warnings.most_common(25)] or ["None."]
    if info:
        out += ["", "Plugin INFO/DEBUG lines by category: " + ", ".join(f"`{k}` {v}" for k, v in info.most_common(10))]
    out.append("")

    out += ["## Freezes", ""]
    for f in freezes:
        out.append(f"- `{f['dump']}` ({f['files']} dumps), plugin on the EDT: **{'yes' if f['plugin_on_edt'] else 'no'}**")
        out += [f"  - `{frame}`" for frame in f["edt_top"][:8]]
    if not freezes:
        out.append("None in the input.")
    return redact("\n".join(out)) + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("paths", nargs="+")
    parser.add_argument("--json")
    parser.add_argument("--around", help="print the raw lines around this time instead of the summary")
    parser.add_argument("--window", type=float, default=3, help="minutes on each side of --around (default 3)")
    args = parser.parse_args()
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

    logs, freezes = read_sources(args.paths)
    if not logs and not freezes:
        sys.exit("No idea*.log or threadDumps-freeze-* in the input")
    entries = []
    for name, text in logs:
        entries.extend(parse_entries(text, name))

    if args.around:
        center = parse_time(args.around)
        delta = timedelta(minutes=args.window)
        shown = 0
        for entry in entries:
            moment = parse_time(entry["ts"])
            if center - delta <= moment <= center + delta and shown < 600:
                print(redact(f"{entry['ts']} {entry['level']:>6} {entry['category']} - {entry['message']}"))
                for extra in entry["extra"][:30]:
                    print(redact(extra))
                shown += 1
        print(f"\n{shown} entries within {args.window} min of {args.around}")
        return

    sessions = sessions_of(entries)
    errors = errors_of(entries)
    for error in errors:
        if is_plugin_error(error) and error.get("session"):
            sessions[error["session"] - 1]["errors"] += 1
    plugin_groups = group_errors([e for e in errors if is_plugin_error(e)])
    other_groups = group_errors([e for e in errors if not is_plugin_error(e)])
    warnings, info = plugin_warnings(entries)
    freeze_info = freeze_summary(freezes)
    hits = known_issues(logs + [(name, text) for files in freezes.values() for name, text in files])
    conflicts = sorted({name for s in sessions for name in s["related_plugins"] if name == "JetBrains Academy"})

    print(render(sessions, plugin_groups, other_groups, warnings, info, freeze_info, hits, conflicts))
    if args.json:
        data = {"sessions": sessions, "plugin_errors": plugin_groups, "other_errors": other_groups,
                "known_issues": hits, "freezes": freeze_info, "conflicts": conflicts}
        text = json.dumps(data, indent=2, default=lambda o: sorted(o) if isinstance(o, set) else dict(o))
        Path(args.json).write_text(redact(text), encoding="utf-8")
        print(f"JSON: {args.json}")


if __name__ == "__main__":
    main()
