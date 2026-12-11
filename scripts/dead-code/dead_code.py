#!/usr/bin/env python3
"""Find unused plugin code: test coverage + the IDE's unused-code inspection, cross-referenced into one report.

Steps (all by default, in this order):
  tests    run every test task with JaCoCo in a worktree, keep the coverage report
  inspect  import the project in a sandbox IntelliJ IDEA with Plugin DevKit and run the unused-code inspection
           twice: with test sources, then with every testSrc directory removed
  report   build dead-code-report.md, findings.csv and untested-files.csv (report.py)

Everything runs in git worktrees of HEAD, so the checkout itself is not touched and its builds keep going.
Takes about an hour; see documentation/DeadCodeAnalysis.md.

Usage:
  dead_code.py                              # everything, for the environmentName in gradle.properties
  dead_code.py --env 262                    # analyze the 2026.2 build
  dead_code.py --steps report               # rebuild the report from the saved results
  dead_code.py --devkit <dir> --runner-env 261 --keep-worktrees

The inspection runs in the IDE of another environment (--runner-env) because Plugin DevKit is not bundled with
IntelliJ IDEA: the script looks for a DevKit installed in a local JetBrains IDE and picks the environment it was
built for. Standard library only.
"""
import argparse
import json
import os
import re
import shutil
import stat
import subprocess
import sys
import time
import zipfile
from datetime import datetime
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
ROOT = SCRIPT_DIR.parent.parent
GRADLEW = "gradlew.bat" if os.name == "nt" else "gradlew"
IDES_CACHE_PROPERTY = "org.jetbrains.intellij.platform.intellijPlatformIdesCache"
SKIP_DIRS = {"build", ".git", ".gradle", ".idea", ".intellijPlatform", ".kotlin", "node_modules", ".claude"}
STEPS = ("tests", "inspect", "report")


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--env", help="environmentName to analyze (default: gradle.properties)")
    parser.add_argument("--runner-env", help="environmentName of the IDE that runs the inspection (default: from DevKit)")
    parser.add_argument("--devkit", help="Plugin DevKit directory, the one holding lib/devkit.jar (default: found locally)")
    parser.add_argument("--steps", default=",".join(STEPS), help="comma-separated: " + ",".join(STEPS))
    parser.add_argument("--out", default=str(ROOT / "build" / "reports" / "dead-code"), help="report directory")
    parser.add_argument("--work-dir", default=str(ROOT / ".claude" / "worktrees"), help="where the worktrees go")
    parser.add_argument("--heap", default="16g", help="-Xmx of the inspecting IDE")
    parser.add_argument("--keep-worktrees", action="store_true", help="keep them (and their builds) for a faster rerun")
    args = parser.parse_args()
    args.steps = [s.strip() for s in args.steps.split(",") if s.strip()]
    unknown = set(args.steps) - set(STEPS)
    if unknown:
        parser.error("unknown steps: " + ", ".join(sorted(unknown)))
    return args


# ---------- small helpers ----------

def read_properties(path):
    result = {}
    for line in Path(path).read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line and not line.startswith(("#", "!")) and "=" in line:
            key, value = line.split("=", 1)
            result[key.strip()] = value.strip()
    return result


def log(message):
    print(f"[{datetime.now():%H:%M:%S}] {message}", flush=True)


def run(cmd, cwd, log_path):
    """Run a command with its output in a log file; returns the exit code."""
    log_path.parent.mkdir(parents=True, exist_ok=True)
    started = time.monotonic()
    log(f"{' '.join(str(c) for c in cmd[:6])} ... (log: {log_path})")
    with open(log_path, "w", encoding="utf-8", buffering=1) as out:
        out.write("$ " + " ".join(str(c) for c in cmd) + "\n")
        code = subprocess.run([str(c) for c in cmd], cwd=cwd, stdout=out, stderr=subprocess.STDOUT).returncode
    log(f"exit {code} after {(time.monotonic() - started) / 60:.1f} min")
    return code


def quoted(path):
    text = str(path).replace("\\", "/")
    return f'"{text}"' if " " in text else text


def git(*args, cwd=ROOT, check=True):
    return subprocess.run(["git", *args], cwd=cwd, check=check, capture_output=True, text=True).stdout.strip()


def ides_cache_args():
    """Reuse the IDEs the checkout already extracted: a new worktree would download and unpack them again."""
    cache = ROOT / ".intellijPlatform" / "ides"
    return [f"-P{IDES_CACHE_PROPERTY}={cache.as_posix()}"] if cache.is_dir() else []


def long_path(path):
    path = os.path.abspath(path)
    return "\\\\?\\" + path if os.name == "nt" and not path.startswith("\\\\?\\") else path


def remove_tree(path):
    def on_error(func, failed, _):
        os.chmod(failed, stat.S_IWRITE)  # read-only files in .git
        func(failed)

    if os.path.exists(path):
        shutil.rmtree(long_path(path), onerror=on_error)


def ensure_worktree(path, sha):
    """A worktree of the commit, with tracked files as committed (testSrc back, gradle.properties restored)."""
    if (path / ".git").exists():
        git("checkout", "--force", "--detach", sha, cwd=path)
    else:
        remove_tree(path)
        git("worktree", "prune")
        git("worktree", "add", "--detach", str(path), sha)
    return path


def remove_worktree(path):
    if not path.exists():
        return
    # git can't delete paths over 260 characters on Windows, which the builds create
    git("worktree", "remove", "--force", str(path), check=False)
    remove_tree(path)
    git("worktree", "prune")


# ---------- Plugin DevKit ----------

def devkit_info(directory):
    jar = Path(directory) / "lib" / "devkit.jar"
    if not jar.is_file():
        return None
    with zipfile.ZipFile(jar) as archive:
        descriptor = archive.read("META-INF/plugin.xml").decode("utf-8", "replace")
    version = re.search(r"<version>([^<]+)</version>", descriptor)
    since = re.search(r'since-build="([\d.]+)', descriptor)
    until = re.search(r'until-build="(\d+)', descriptor)
    since_build = version_key(since.group(1)) if since else [0]
    return {"dir": str(directory), "version": version.group(1) if version else "?", "since_build": since_build,
            "since": since_build[0], "until": int(until.group(1)) if until else 10 ** 6}


def installed_devkits():
    home = Path.home()
    roots = [ROOT / ".intellijPlatform" / "ides"]
    if os.name == "nt":
        roots.append(Path(os.environ.get("APPDATA", home)) / "JetBrains")
    elif sys.platform == "darwin":
        roots.append(home / "Library" / "Application Support" / "JetBrains")
    else:
        roots.append(home / ".local" / "share" / "JetBrains")
    found = []
    for root in roots:
        for pattern in ("*/plugins/devkit", "*/devkit"):
            for directory in root.glob(pattern) if root.is_dir() else []:
                info = devkit_info(directory)
                if info:
                    found.append(info)
    return found


def version_key(version):
    return [int(p) if p.isdigit() else 0 for p in version.split(".")]


def ide_build(env):
    """Build number of the environment's IntelliJ IDEA, if the IDE cache has it: [261, 27258, 48]."""
    version = read_properties(ROOT / f"gradle-{env}.properties").get("ideaVersion", "")
    build_txt = ROOT / ".intellijPlatform" / "ides" / version / "build.txt"
    if not version or not build_txt.is_file():
        return None
    return version_key(build_txt.read_text(encoding="utf-8").strip().split("-")[-1])


def compatible(devkit, env):
    if not devkit["since"] <= env <= devkit["until"]:
        return False
    build = ide_build(env)
    return build is None or devkit["since_build"] <= build


def choose_runner(args):
    """DevKit and the environment whose IDE can load it."""
    available = {int(m.group(1)) for p in ROOT.glob("gradle-*.properties") if (m := re.fullmatch(r"gradle-(\d+)\.properties", p.name))}
    if args.devkit:
        candidates = [devkit_info(args.devkit)]
        if candidates[0] is None:
            raise SystemExit(f"{args.devkit} is not a Plugin DevKit directory: no lib/devkit.jar")
    else:
        candidates = installed_devkits()
    envs = [int(args.runner_env)] if args.runner_env else available
    candidates = [c for c in candidates if any(compatible(c, env) for env in envs)]
    if not candidates:
        raise SystemExit(f"No Plugin DevKit that loads in the IDE of environment {', '.join(map(str, sorted(envs)))} "
                         "was found. Install DevKit in an IntelliJ IDEA of that version, or pass its directory "
                         "with --devkit.")
    devkit = max(candidates, key=lambda c: version_key(c["version"]))
    runner_env = max(e for e in envs if compatible(devkit, e))
    return devkit, runner_env


# ---------- steps ----------

def count_tests(root):
    tests = failures = 0
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = [d for d in dirnames if d not in (".git", ".gradle", ".intellijPlatform", "node_modules")]
        if "test-results" in Path(dirpath).parts:
            for name in filenames:
                if name.startswith("TEST-") and name.endswith(".xml"):
                    head = Path(dirpath, name).read_text(encoding="utf-8", errors="replace")[:2000]
                    match = re.search(r'tests="(\d+)".*?failures="(\d+)".*?errors="(\d+)"', head, re.S)
                    if match:
                        tests += int(match.group(1))
                        failures += int(match.group(2)) + int(match.group(3))
    return tests, failures


def step_tests(args, env, sha, out, logs):
    worktree = ensure_worktree(Path(args.work_dir) / "dead-code-tests", sha)
    init = ROOT / "scripts" / "coverage.init.gradle.kts"
    gradle = [worktree / GRADLEW, "-I", init.as_posix(), f"-PenvironmentName={env}", *ides_cache_args()]
    if run([*gradle, "test", "--continue"], worktree, logs / "tests.log") != 0:
        log("some tests failed: coverage is still collected from the rest, see tests.log")
    if run([*gradle, "testCoverageReport"], worktree, logs / "test-coverage.log") != 0:
        raise SystemExit(f"testCoverageReport failed, see {logs / 'test-coverage.log'}")
    tests, failures = count_tests(worktree)
    log(f"{tests} tests, {failures} failed")
    report = worktree / "build" / "reports" / "coverage" / str(env) / "tests"
    remove_tree(out / "test-coverage")
    shutil.copytree(report, out / "test-coverage")
    return {"tests": tests, "test_failures": failures}


def inspection_ok(results):
    """An inspection of an unimported project finds nearly nothing: no module source roots."""
    path = results / "unused.xml"
    return path.exists() and "intellij-plugin/hs-core/src/" in path.read_text(encoding="utf-8", errors="replace")


def inspection_failure(name, results, gradle_log, idea_log):
    """Why an inspection has no results in hs-core, as far as its output tells."""
    if not results.joinpath(".descriptions.xml").exists():
        return f"the inspection {name} didn't run, see {gradle_log}"
    if not any(p.name != ".descriptions.xml" for p in results.glob("*.xml")):
        # The IDE drops an exception of its inspection task: the log doesn't say why it stopped
        return (f"the inspection {name} stopped before it analyzed anything: only .descriptions.xml was written. "
                f"See 'When it fails' in documentation/DeadCodeAnalysis.md and {idea_log}")
    return (f"the inspection {name} found nothing in intellij-plugin/hs-core/src: the project has no module sources, "
            f"the Gradle import didn't finish. See {idea_log}")


def step_inspect(args, env, runner_env, devkit, sha, out, logs):
    work = Path(args.work_dir)
    runner = ensure_worktree(work / "dead-code-runner", sha)
    target = ensure_worktree(work / "dead-code-target", sha)
    # The sandbox IDE runs Gradle in the target itself: it needs the environment and the shared IDE cache there
    extra = [f"environmentName={env}"] + [a[2:] for a in ides_cache_args()]
    with open(target / "gradle.properties", "a", encoding="utf-8") as fh:
        fh.write("\n# dead-code analysis, local only\n" + "\n".join(extra) + "\n")

    run_idea = [runner / GRADLEW, f"-PenvironmentName={runner_env}",
                "-I", (SCRIPT_DIR / "inspect.init.gradle.kts").as_posix(),
                f"-PdeadCode.devkit={Path(devkit['dir']).as_posix()}", f"-PdeadCode.heap={args.heap}",
                *ides_cache_args(), ":intellij-plugin:runIdea"]
    sandbox_logs = runner / ".intellijPlatform" / "sandbox"

    def keep_idea_log(name):
        for idea_log in sandbox_logs.glob("*/log_runIdea/idea.log"):
            shutil.copyfile(idea_log, logs / name)

    # The first import takes a quarter of an hour: done here, so that `inspect` opens a project that is imported and
    # indexed, and only waits for what changed since (the init script makes it wait)
    code = run([*run_idea, f"--args=warmup --project-dir={quoted(target)}"], runner, logs / "warmup.log")
    keep_idea_log("idea-warmup.log")
    if code != 0:
        raise SystemExit(f"warmup failed, see {logs / 'warmup.log'} and {logs / 'idea-warmup.log'}")

    profile = quoted(SCRIPT_DIR / "inspection-profile.xml")
    for name, prepare in (("with-tests", None), ("without-tests", remove_test_sources)):
        if prepare:
            prepare(target)
        results = out / "inspection" / name
        remove_tree(results)
        results.mkdir(parents=True)
        code = run([*run_idea, f"--args=inspect {quoted(target)} {profile} {quoted(results)} -v1"],
                   runner, logs / f"inspect-{name}.log")
        keep_idea_log(f"idea-inspect-{name}.log")
        if code != 0 or not inspection_ok(results):
            raise SystemExit(inspection_failure(name, results, logs / f"inspect-{name}.log",
                                                logs / f"idea-inspect-{name}.log"))


def remove_test_sources(target):
    removed = []
    for dirpath, dirnames, _ in os.walk(target):
        if "testSrc" in dirnames:
            removed.append(Path(dirpath) / "testSrc")
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS and d != "testSrc"]
    for path in removed:
        remove_tree(path)
    log(f"removed {len(removed)} testSrc directories")


def step_report(env, runner_env, out):
    inspector = "IntelliJ IDEA"
    properties = ROOT / f"gradle-{runner_env}.properties"
    if runner_env and properties.exists():
        inspector += " " + read_properties(properties).get("ideaVersion", "").split("-")[-1]
    cmd = [sys.executable, "-I", SCRIPT_DIR / "report.py",
           "--with-tests", out / "inspection" / "with-tests", "--without-tests", out / "inspection" / "without-tests",
           "--coverage", out / "test-coverage" / "coverage.xml", "--sources", ROOT, "--env", env,
           "--inspector", inspector, "--out", out]
    subprocess.run([str(c) for c in cmd], check=True)
    log(f"report: {out / 'dead-code-report.md'}")


def main():
    args = parse_args()
    out = Path(args.out).resolve()
    logs = out / "logs"
    out.mkdir(parents=True, exist_ok=True)
    run_file = out / "run.json"
    meta = json.loads(run_file.read_text(encoding="utf-8")) if run_file.exists() else {}
    env = args.env or meta.get("env") or read_properties(ROOT / "gradle.properties")["environmentName"]
    sha = git("rev-parse", "HEAD")
    work = Path(args.work_dir)

    if "tests" in args.steps:
        log(f"tests with coverage, environment {env}, commit {sha[:9]}")
        meta.update(step_tests(args, env, sha, out, logs))
        meta.update({"env": env, "tests_commit": sha, "tests_date": datetime.now().isoformat(timespec="minutes")})

    if "inspect" in args.steps:
        devkit, runner_env = choose_runner(args)
        log(f"inspection of environment {env} in the IDE of environment {runner_env}, DevKit {devkit['version']}")
        step_inspect(args, env, runner_env, devkit, sha, out, logs)
        meta.update({"env": env, "inspect_commit": sha, "runner_env": runner_env, "devkit": devkit["version"],
                     "inspect_date": datetime.now().isoformat(timespec="minutes")})

    run_file.write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")
    for step in ("tests", "inspect"):
        commit = meta.get(f"{step}_commit")
        if commit and commit != sha:
            log(f"note: the saved {step} results are of commit {commit[:9]}, HEAD is {sha[:9]}")

    if not args.keep_worktrees:
        used = {"tests": ["dead-code-tests"], "inspect": ["dead-code-runner", "dead-code-target"]}
        for step in args.steps:
            for name in used.get(step, []):
                remove_worktree(work / name)

    if "report" in args.steps:
        step_report(env, meta.get("runner_env"), out)


if __name__ == "__main__":
    main()
