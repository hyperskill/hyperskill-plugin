#!/usr/bin/env python3
"""Map a released Hyperskill Academy version to the main commit it was built from, and back.

The repository has no release tags: publish.yaml uploads every green main build, so a release is the
last first-parent commit on origin/main before its Marketplace upload time (and that commit's
gradle.properties must carry the same pluginVersion; the script checks it).

Usage:
  release_ref.py 2026.22-2026.2          # the commit of that release, and what main has gained since
  release_ref.py 2026.22                 # same, any platform variant
  release_ref.py --contains <commit>     # the first release that ships this commit (the "fixed in" version)
  release_ref.py --list                  # every release with its date

Options: --repo-root DIR, --remote-ref origin/main, --fetch (git fetch origin first).
Reads https://plugins.jetbrains.com/api/plugins/28001/updates. Standard library only.
"""

import argparse
import json
import subprocess
import sys
import urllib.request
from datetime import datetime, timezone

UPDATES_URL = "https://plugins.jetbrains.com/api/plugins/28001/updates?size=500"


def git(root, *args, check=True):
    result = subprocess.run(["git", *args], cwd=root, capture_output=True, text=True)
    if check and result.returncode:
        sys.exit(f"git {' '.join(args)}: {result.stderr.strip()}")
    return result.stdout.strip()


def releases():
    """[(plugin version, platform, upload time)] oldest first; one entry per platform variant."""
    request = urllib.request.Request(UPDATES_URL, headers={"User-Agent": "release-ref"})
    with urllib.request.urlopen(request, timeout=60) as response:
        updates = json.loads(response.read())
    result = []
    for update in updates:
        if update.get("channel"):
            continue  # pre-release channels are not built from main
        version, _, platform = update["version"].partition("-")
        uploaded = datetime.fromtimestamp(int(update["cdate"]) / 1000, tz=timezone.utc)
        result.append((version, platform, uploaded))
    return sorted(result, key=lambda r: r[2])


def by_version(items):
    """plugin version -> earliest upload time and its platforms."""
    grouped = {}
    for version, platform, uploaded in items:
        entry = grouped.setdefault(version, {"uploaded": uploaded, "platforms": []})
        entry["uploaded"] = min(entry["uploaded"], uploaded)
        entry["platforms"].append(platform)
    return grouped


def commit_before(root, ref, moment):
    return git(root, "rev-list", "-1", "--first-parent", f"--before={moment.isoformat()}", ref)


def plugin_version_at(root, commit):
    text = git(root, "show", f"{commit}:gradle.properties", check=False)
    return next((line.split("=", 1)[1].strip() for line in text.splitlines() if line.startswith("pluginVersion=")), None)


def describe(root, ref, version, entry):
    commit = commit_before(root, ref, entry["uploaded"])
    if not commit:
        return f"{version}: no commit on {ref} before {entry['uploaded']:%Y-%m-%d %H:%M} UTC"
    at = plugin_version_at(root, commit)
    check = "matches" if at == version else f"**MISMATCH: gradle.properties says {at}**"
    subject = git(root, "log", "-1", "--format=%h %ad %s", "--date=short", commit)
    return (f"{version} uploaded {entry['uploaded']:%Y-%m-%d %H:%M} UTC for {', '.join(sorted(entry['platforms']))}\n"
            f"  built from {subject}\n  pluginVersion at that commit: {at} ({check})")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("version", nargs="?")
    parser.add_argument("--contains")
    parser.add_argument("--list", action="store_true")
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--remote-ref", default="origin/main")
    parser.add_argument("--fetch", action="store_true")
    args = parser.parse_args()
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    root = git(args.repo_root, "rev-parse", "--show-toplevel")
    if args.fetch:
        git(root, "fetch", "-q", "origin")

    grouped = by_version(releases())
    ordered = sorted(grouped.items(), key=lambda kv: kv[1]["uploaded"])

    if args.list:
        for version, entry in ordered:
            print(f"{version}  {entry['uploaded']:%Y-%m-%d %H:%M} UTC  {', '.join(sorted(entry['platforms']))}")
        return

    if args.contains:
        sha = git(root, "rev-parse", args.contains)
        for version, entry in ordered:
            commit = commit_before(root, args.remote_ref, entry["uploaded"])
            if commit and subprocess.run(["git", "merge-base", "--is-ancestor", sha, commit], cwd=root).returncode == 0:
                print(f"First shipped in {version} ({entry['uploaded']:%Y-%m-%d} UTC)")
                return
        on_main = subprocess.run(["git", "merge-base", "--is-ancestor", sha, args.remote_ref], cwd=root).returncode == 0
        print(f"Not released yet ({'on' if on_main else 'not on'} {args.remote_ref}); "
              f"the next release will be the pluginVersion of {args.remote_ref}: "
              f"{plugin_version_at(root, git(root, 'rev-parse', args.remote_ref))}")
        return

    if not args.version:
        parser.error("give a version, --contains or --list")
    version = args.version.split("-", 1)[0]
    if version not in grouped:
        known = ", ".join(v for v, _ in ordered[-6:])
        sys.exit(f"{args.version} is not on the Marketplace stable channel (latest: {known})")
    print(describe(root, args.remote_ref, version, grouped[version]))
    commit = commit_before(root, args.remote_ref, grouped[version]["uploaded"])
    since = git(root, "log", "--first-parent", "--format=%h %ad %s", "--date=short", f"{commit}..{args.remote_ref}")
    newer = [v for v, e in ordered if e["uploaded"] > grouped[version]["uploaded"]]
    print(f"Newer releases: {', '.join(newer) or 'none'}")
    print(f"Commits on {args.remote_ref} since then ({len(since.splitlines()) if since else 0}):")
    for line in since.splitlines()[:40]:
        print("  " + line)
    print(f"\nRead the code as the user ran it: git show {commit[:12]}:<path>, or git worktree add <dir> {commit[:12]}")


if __name__ == "__main__":
    main()
