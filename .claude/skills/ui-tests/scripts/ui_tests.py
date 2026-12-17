#!/usr/bin/env python3
"""Run the UI tests of the IntelliJ plugin or of the VS Code extension, and let an agent follow them.

  ui_tests.py run intellij [--tests PATTERN] [--env 263] [--ide-home DIR] [--repo DIR]
  ui_tests.py run vscode --repo DIR [--tests PATTERN] [--vscode-cache DIR] [--vscode-version VERSION]
  ui_tests.py watch  [RUN_DIR | --client intellij|vscode]
  ui_tests.py status [RUN_DIR | --client intellij|vscode]
  ui_tests.py stop   [RUN_DIR | --client intellij|vscode]

`run` works in the foreground until the tests end: start it in the background and follow it with `watch`, which
prints one line per event and ends with the run. A run keeps in its directory (its path is the first line `run`
prints, and <runs>/<client>.current names the latest one):

  events.jsonl  one JSON object per event: run, phase, test, step, picture, test-end, note, end
  status.json   where the run is now, rewritten on every event
  result.json   written at the end: the state, and every test with its steps, error and artifacts
  output.log    everything the build and the tests printed

Exit codes of `run`: 0 the tests passed, 1 a test failed, 2 the build or the setup failed, 3 another run of the
client or another build in the checkout is going on, 4 stopped. Standard library only.
"""

import argparse
import json
import os
import re
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
from datetime import datetime
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parent
RUNS = Path(tempfile.gettempdir()) / "uit"
SHORT = {"intellij": "ij", "vscode": "vsc"}
IS_WINDOWS = os.name == "nt"
HEARTBEAT_SECONDS = 180
# The test IDE's built-in server and Driver's JMX port: one test IDE at a time can have them
INTELLIJ_PORTS = (11111, 7777)


# ---------------------------------------------------------------------------------------------------- processes

def pid_alive(pid):
    if not pid:
        return False
    if IS_WINDOWS:
        import ctypes
        kernel32 = ctypes.windll.kernel32
        handle = kernel32.OpenProcess(0x1000, False, int(pid))  # PROCESS_QUERY_LIMITED_INFORMATION
        if not handle:
            return False
        code = ctypes.c_ulong()
        kernel32.GetExitCodeProcess(handle, ctypes.byref(code))
        kernel32.CloseHandle(handle)
        return code.value == 259  # STILL_ACTIVE
    try:
        os.kill(int(pid), 0)
        return True
    except OSError:
        return False


def kill_tree(pid):
    if not pid_alive(pid):
        return
    if IS_WINDOWS:
        subprocess.run(["taskkill", "/T", "/F", "/PID", str(pid)], capture_output=True)
    else:
        try:
            os.killpg(os.getpgid(int(pid)), signal.SIGTERM)
        except OSError:
            pass


def kill_by_path(path):
    """Processes whose command line holds the path, such as the test IDE that Gradle left when it was stopped."""
    if IS_WINDOWS:
        literal = str(path).replace("'", "''")
        script = ("Get-CimInstance Win32_Process | Where-Object { $_.CommandLine -and "
                  f"$_.CommandLine.Contains('{literal}') }} | ForEach-Object {{ Stop-Process -Id $_.ProcessId -Force }}")
        subprocess.run(["powershell", "-NoProfile", "-NonInteractive", "-Command", script], capture_output=True)
    else:
        subprocess.run(["pkill", "-f", str(path)], capture_output=True)


def port_taken(port):
    with socket.socket() as sock:
        sock.settimeout(0.5)
        return sock.connect_ex(("127.0.0.1", port)) == 0


def gradle_builds_in(repo):
    """Command lines of Gradle wrapper clients that build this checkout, or None if processes can't be listed."""
    if IS_WINDOWS:
        script = ("Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | "
                  "Where-Object { $_.CommandLine -match 'gradle-wrapper.jar|GradleWrapperMain' } | "
                  "ForEach-Object { \"$($_.ProcessId) $($_.CommandLine)\" }")
        cmd = ["powershell", "-NoProfile", "-NonInteractive", "-Command", script]
    else:
        cmd = ["ps", "-eo", "pid,args"]
    try:
        out = subprocess.run(cmd, capture_output=True, text=True, timeout=60).stdout
    except (OSError, subprocess.SubprocessError):
        return None

    def normalized(text):
        return re.sub(r"/+", "/", text.replace("\\", "/")).lower()

    marker = normalized(str(repo / "gradle" / "wrapper" / "gradle-wrapper.jar"))
    return [line.strip()[:200] for line in out.splitlines() if marker in normalized(line)]


# ---------------------------------------------------------------------------------------------------- the run

class Run:
    """The files of one run, and the events that go into them."""

    def __init__(self, directory):
        self.dir = Path(directory)
        self.status = {}
        self.tests = []  # dicts in the order the tests started
        self.started = time.time()

    @staticmethod
    def create(client, repo):
        run_id = datetime.now().strftime("%m%d-%H%M%S") + "-" + SHORT[client]
        run = Run(RUNS / run_id)
        run.dir.mkdir(parents=True)
        (RUNS / f"{client}.current").write_text(str(run.dir), encoding="utf-8")
        run.status = {"run_id": run_id, "client": client, "repo": str(repo), "run_dir": str(run.dir), "pid": os.getpid(),
                      "child_pid": None, "state": "running", "phase": None, "current_test": None,
                      "current_step": None, "step_since": None, "tests": {}, "started_at": now(), "updated_at": now()}
        return run

    def test(self, name):
        for test in self.tests:
            if test["name"] == name:
                return test
        test = {"name": name, "status": "running", "steps": [], "pictures": [], "error": None, "where": None,
                "duration_s": None, "started": time.time()}
        self.tests.append(test)
        return test

    def emit(self, kind, text, **fields):
        event = {"time": now(), "event": kind, "text": text, **fields}
        with open(self.dir / "events.jsonl", "a", encoding="utf-8", newline="\n") as events:
            events.write(json.dumps(event, ensure_ascii=False) + "\n")
        print(f"{datetime.now():%H:%M:%S} {text}", flush=True)
        self.status["updated_at"] = event["time"]
        if kind == "phase":
            self.status["phase"] = fields["phase"]
        elif kind == "test":
            self.status.update(current_test=fields["test"], current_step=None, step_since=event["time"])
            self.status["tests"][fields["test"]] = "running"
        elif kind == "step":
            self.status.update(current_step=fields["step"], step_since=event["time"])
        elif kind == "test-end":
            self.status["tests"][fields["test"]] = fields["status"]
            self.status.update(current_test=None, current_step=None)
        elif kind == "end":
            self.status["state"] = fields["state"]
            self.status["result"] = str(self.dir / "result.json")
        self.save_status()

    def save_status(self):
        write_json(self.dir / "status.json", self.status)

    def stop_requested(self):
        return (self.dir / "stop-requested").exists()


def now():
    return datetime.now().astimezone().isoformat(timespec="seconds")


def write_json(path, data):
    temporary = path.with_suffix(".tmp")
    temporary.write_text(json.dumps(data, indent=2, ensure_ascii=False), encoding="utf-8")
    os.replace(temporary, path)


def git(repo, *args):
    try:
        return subprocess.run(["git", "-C", str(repo), *args], capture_output=True, text=True, check=True).stdout.strip()
    except (OSError, subprocess.CalledProcessError):
        return None


def main_checkout(repo):
    """The checkout a worktree belongs to: its caches (extracted IDEs, downloaded VS Code) can be shared."""
    common = git(repo, "rev-parse", "--path-format=absolute", "--git-common-dir")
    return Path(common).parent if common else None


def stream(run, cmd, cwd, env, on_line):
    """Runs a command, writes what it prints to output.log and hands every line to on_line. Returns the exit code."""
    cmd = [str(part) for part in cmd]
    with open(run.dir / "output.log", "a", encoding="utf-8", buffering=1) as log:
        log.write("$ " + subprocess.list2cmdline(cmd) + "\n")
        process = subprocess.Popen(cmd, cwd=cwd, env=env, stdout=subprocess.PIPE,
                                   stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace",
                                   start_new_session=not IS_WINDOWS)
        run.status["child_pid"] = process.pid
        run.save_status()
        for line in process.stdout:
            log.write(line)
            on_line(line.rstrip("\r\n"))
        code = process.wait()
        run.status["child_pid"] = None
        run.save_status()
        return code


def lock(client):
    """One run of a client at a time: the lock names the run that holds it, and a run that died gives it up."""
    path = RUNS / f"{client}.lock"
    if path.exists():
        try:
            holder = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            holder = {}
        if pid_alive(holder.get("pid")):
            return holder
    path.write_text(json.dumps({"pid": os.getpid(), "run_dir": None}), encoding="utf-8")
    return None


def prune(client, keep=3):
    """The work directory of an IntelliJ run holds a config and a system directory per test IDE, up to 2 GB a run: only
    the latest runs keep it. Every run keeps its events, output and result."""
    runs = sorted(path for path in RUNS.glob(f"*-{SHORT[client]}") if path.is_dir())
    for run_dir in runs[:-keep] if keep else runs:
        if (run_dir / "w").exists() and read_status(run_dir).get("state") != "running":
            shutil.rmtree(run_dir / "w", ignore_errors=True)


def unlock(client):
    try:
        (RUNS / f"{client}.lock").unlink()
    except OSError:
        pass


# ---------------------------------------------------------------------------------------------------- IntelliJ

GRADLE_TEST = re.compile(r"^(\w+) > (.+?)(\(\))? (STARTED|PASSED|FAILED|SKIPPED)$")
MARKER = re.compile(r"^\s*\[ui-(test|step|picture)\] (.*)$")


def run_intellij(run, args):
    repo = Path(args.repo or git(Path.cwd(), "rev-parse", "--show-toplevel") or Path.cwd()).resolve()
    if not (repo / "intellij-plugin" / "testUi").is_dir():
        return setup_failed(run, f"{repo} has no intellij-plugin/testUi: is it a checkout of hyperskill-plugin?")
    builds = gradle_builds_in(repo)
    if builds:
        return busy(run, f"another Gradle build runs in {repo}; run the UI tests from a worktree of your own: {builds[0]}")
    taken = [port for port in INTELLIJ_PORTS if port_taken(port)]
    if taken:
        return busy(run, f"ports {taken} are taken: another test IDE is running")

    env_name = args.env or read_property(repo / "gradle.properties", "environmentName")
    work = run.dir / "w"
    gradlew = repo / ("gradlew.bat" if IS_WINDOWS else "gradlew")
    cmd = [gradlew, ":intellij-plugin:testUi", "--console=plain", f"-PenvironmentName={env_name}", f"-PuiTestWorkDir={work}"]
    if args.ide_home:
        cmd.append(f"-PuiTestIdeHome={Path(args.ide_home).resolve()}")
    main = main_checkout(repo)
    shared_ides = main / ".intellijPlatform" / "ides" if main else None
    if main and main.resolve() != repo and shared_ides.is_dir():
        # A worktree would otherwise extract its own IDEs: gigabytes and minutes per environment
        cmd.append(f"-Porg.jetbrains.intellij.platform.intellijPlatformIdesCache={shared_ides}")
    cmd += args.gradle_arg or []
    if args.tests:
        cmd += ["--tests", args.tests]
    # java.exe on Windows replaces an argument with a wildcard by the files it matches in the current directory, quoted
    # or not: in the checkout `*java*` became `.java-version`, and no test ran. Gradle starts in an empty directory
    # and finds the checkout by -p
    empty = run.dir / "cwd"
    empty.mkdir()
    cmd[1:1] = ["-p", repo]

    run.emit("run", f"run {run.status['run_id']}: IntelliJ UI tests of {repo} at {git(repo, 'rev-parse', '--short', 'HEAD')}, "
                    f"platform {env_name}, files in {run.dir}", repo=str(repo), env=env_name, work_dir=str(work))
    state = {"test": None, "failure": None, "test_names": {}, "errors": [], "wrong": None, "testing": False}
    since = time.time()

    def on_line(line):
        if state["failure"] is not None:
            # After FAILED Gradle prints the exception, indented, with its causes
            if (line.startswith("    ") or not line.strip()) and len(state["failure"]) < 300:
                state["failure"].append(line)
                return
            error, where = summarize_failure("\n".join(state["failure"]))
            if error:
                test = run.test(state["test"])
                test["error"], test["where"] = error, where
                run.emit("note", f"  error: {error[:300]}" + (f" ({where})" if where else ""), test=state["test"],
                         error=error, where=where)
            state["failure"], state["test"] = None, None
        task = re.match(r"^> Task (\S+)", line)
        if task:
            if task.group(1) == ":intellij-plugin:testUi" and not state["testing"]:
                state["testing"] = True
                run.emit("phase", "phase: tests (each starts an IDE, 0.5-2 min)", phase="tests")
            elif run.status["phase"] is None:
                run.emit("phase", "phase: build (several minutes in a new checkout)", phase="build")
            return
        match = GRADLE_TEST.match(line)
        if match:
            name, result = match.group(2), match.group(4)
            if result == "STARTED":
                state["test"], state["failure"] = name, None
                run.test(name)
                run.emit("test", f"test started: {name}", test=name)
            else:
                finish_test(run, name, result.lower(), state)
            return
        marker = MARKER.match(line)
        if marker and state["test"]:
            kind, text = marker.groups()
            test = run.test(state["test"])
            if kind == "test":
                state["test_names"][state["test"]] = text.strip()
            elif kind == "step":
                test["steps"].append(text)
                run.emit("step", f"  step: {text}", test=state["test"], step=text)
            else:
                test["pictures"].append(text)
                run.emit("picture", f"  picture of the IDE windows: {text}", test=state["test"], picture=text)
            return
        if line.startswith("e: ") or (state["wrong"] is not None and line.strip()):
            state["errors"].append(line.strip())
        if line.startswith("* What went wrong:"):
            state["wrong"] = True
        elif state["wrong"] and not line.strip():
            state["wrong"] = None

    code = stream(run, cmd, empty, os.environ.copy(), on_line)
    if run.stop_requested():
        kill_by_path(work)
    read_junit(run, repo, since)
    for test in run.tests:
        test["artifacts"] = intellij_artifacts(work, state["test_names"].get(test["name"]))
    return finish(run, code, state["errors"], notes=[
        "desktop_screenshots show the whole screen, not only the IDE: don't open or share them",
        f"the course projects the IDEs created are in {work / 'projects'}"])


def finish_test(run, name, status, state):
    test = run.test(name)
    test["status"] = {"passed": "passed", "failed": "failed", "skipped": "skipped"}[status]
    test["duration_s"] = round(time.time() - test.pop("started"), 1)
    if status == "failed":
        # The test's own output is printed before FAILED; the exception comes after it, see read_junit
        state["failure"] = []
    else:
        state["test"] = None
    text = f"test {test['status'].upper() if status == 'failed' else test['status']}: {name} ({test['duration_s']:.0f} s)"
    if status == "failed" and test["steps"]:
        text += f", after the step: {test['steps'][-1]}"
    run.emit("test-end", text, test=name, status=test["status"], duration_s=test["duration_s"],
             last_step=test["steps"][-1] if test["steps"] else None)


def read_junit(run, repo, since):
    """Failure messages from the JUnit XML of testUi: the output only has them after the FAILED line."""
    for path in (repo / "intellij-plugin" / "build" / "test-results" / "testUi").glob("TEST-*.xml"):
        if path.stat().st_mtime < since:
            continue
        try:
            suite = ET.parse(path).getroot()
        except ET.ParseError:
            continue
        shutil.copy(path, run.dir / path.name)
        for case in suite.iter("testcase"):
            name = re.sub(r"\(\)$", "", case.get("name", ""))
            test = run.test(name)
            test.pop("started", None)
            if test["duration_s"] is None:
                test["duration_s"] = float(case.get("time") or 0)
            problem = case.find("failure")
            if problem is None:
                problem = case.find("error")
            if problem is not None:
                test["status"] = "failed"
                trace = problem.text or problem.get("message") or ""
                test["error"], test["where"] = summarize_failure(trace)
                test["stack"] = "\n".join(ANSI.sub("", line) for line in trace.strip().splitlines()[:40])
            elif case.find("skipped") is not None:
                test["status"] = "skipped"
            elif test["status"] == "running":
                test["status"] = "passed"


# Starter colours its errors; the JUnit XML has `?` where the escape character was
ANSI = re.compile(r"(?:\x1b|\?)\[[0-9;]*m")
TEST_LINE = re.compile(r"\((\w+Test\.kt:\d+)\)")


def summarize_failure(trace):
    """The message of the exception that failed a test, its root cause first, and the line of the test it came from.

    Starter wraps what fails inside the IDE's session in a DriverWithContextError with no message of its own."""
    lines = [ANSI.sub("", line).strip() for line in trace.splitlines()]
    lines = [line for line in lines if line]
    message = None
    for index, line in enumerate(lines):
        if line.startswith("Caused by:"):
            cause = line[len("Caused by:"):].strip()
            message = cause or (lines[index + 1] if index + 1 < len(lines) else None)
    if not message:
        message = next((line for line in lines
                        if not line.startswith("at ") and not line.endswith(":") and not line.startswith("----")), "")
    where = next((match.group(1) for line in lines for match in [TEST_LINE.search(line)] if match), None)
    return message, where


def intellij_artifacts(work, test_name):
    """Where the test's IDE kept its log, its component tree and its pictures, and the requests to the mock server."""
    found = {"requests": None, "idea_log": None, "ui_hierarchy": None, "window_pictures": [], "desktop_screenshots": []}
    if not test_name:
        return found
    requests = work / f"{test_name}-requests.txt"
    found["requests"] = str(requests) if requests.exists() else None
    for root in (work / "starter" / "out" / "ide-tests" / "tests").glob(f"*/{test_name}"):
        for log in root.rglob("idea.log"):
            if log.parent.name == "log":
                found["idea_log"] = str(log)
        for tree in root.rglob("ui.html"):
            found["ui_hierarchy"] = str(tree)
        for picture in sorted(root.rglob("*.png")):
            if "screenshots" not in picture.parts:
                continue
            if picture.name.startswith("full_screen"):
                found["desktop_screenshots"].append(str(picture))
            elif picture.stat().st_size > BLANK_PICTURE_BYTES:
                found["window_pictures"].append(str(picture))
    return found


# Every window of the IDE is drawn, the hidden ones too: the welcome frame and finished dialogs give a blank picture
# of a few kilobytes, while a window with anything in it takes tens
BLANK_PICTURE_BYTES = 4096


def read_property(path, name):
    for line in path.read_text(encoding="utf-8").splitlines():
        key, _, value = line.partition("=")
        if key.strip() == name:
            return value.strip()
    return None


# ---------------------------------------------------------------------------------------------------- VS Code

def run_vscode(run, args):
    if not args.repo:
        return setup_failed(run, "--repo: the checkout of hyperskill-plugin-vscode to test")
    repo = Path(args.repo).resolve()
    if not (repo / "test" / "ui" / "playwright.config.ts").exists():
        return setup_failed(run, f"{repo} has no test/ui/playwright.config.ts: the UI tests came with "
                                 "hyperskill/hyperskill-plugin-vscode#13")
    env = os.environ.copy()
    env["UIT_RUN_DIR"] = str(run.dir)
    # The tests make VS Code a home in the temporary directory and remove it when they close it. A stopped run never
    # closes it, so the run gives them a temporary directory of its own and removes it at the end
    temporary = run.dir / "tmp"
    temporary.mkdir()
    for name in ("TEMP", "TMP", "TMPDIR"):
        env[name] = str(temporary)
    if args.vscode_version:
        env["VSCODE_VERSION"] = args.vscode_version
    cache = args.vscode_cache
    main = main_checkout(repo)
    if not cache and not list((repo / ".vscode-test").glob("vscode-*")) and main and list((main / ".vscode-test").glob("vscode-*")):
        cache = main / ".vscode-test"  # a worktree takes the VS Code its main checkout downloaded
    if cache:
        env["VSCODE_TEST_CACHE"] = str(Path(cache).resolve())

    run.emit("run", f"run {run.status['run_id']}: VS Code UI tests of {repo} at {git(repo, 'rev-parse', '--short', 'HEAD')}, "
                    f"files in {run.dir}", repo=str(repo))
    npm, npx = shutil.which("npm"), shutil.which("npx")
    if not npm or not npx:
        return setup_failed(run, "npm and npx are not on PATH")
    if not (repo / "node_modules" / "@playwright" / "test" / "package.json").exists():
        run.emit("phase", "phase: install (npm ci)", phase="install")
        if stream(run, [npm, "ci", "--no-audit", "--no-fund"], repo, env, lambda line: None) != 0:
            return finish(run, 2, ["npm ci failed, see output.log"])
    run.emit("phase", "phase: build (esbuild)", phase="build")
    if stream(run, ["node", "esbuild.mjs"], repo, env, lambda line: None) != 0:
        return finish(run, 2, ["node esbuild.mjs failed, see output.log"])

    run.emit("phase", "phase: tests (each starts VS Code)", phase="tests")
    reporter = (SCRIPTS / "playwright_events.cjs").as_posix()
    cmd = [npx, "playwright", "test", "-c", "test/ui", f"--reporter=list,{reporter}"]
    if args.tests:
        cmd += ["-g", args.tests]
    errors = []

    def on_line(line):
        if not line.startswith("@@uit "):
            return
        event = json.loads(line[len("@@uit "):])
        kind = event["event"]
        if kind == "test":
            run.test(event["title"])
            run.emit("test", f"test started: {event['title']}", test=event["title"])
        elif kind == "step":
            run.test(event["test"])["steps"].append(event["title"])
            run.emit("step", f"  step: {event['title']}", test=event["test"], step=event["title"])
        elif kind == "test-end":
            test = run.test(event["title"])
            test.pop("started", None)
            test["status"] = "passed" if event["status"] == "passed" else "skipped" if event["status"] == "skipped" else "failed"
            test["duration_s"] = round(event["duration_ms"] / 1000, 1)
            test["error"] = event.get("error")
            pictures = [a["path"] for a in event["attachments"] if a["contentType"] == "image/png"]
            files = {a["name"]: a["path"] for a in event["attachments"] if a["contentType"] != "image/png"}
            test["artifacts"] = {"window_pictures": pictures, **files}
            text = f"test {'FAILED' if test['status'] == 'failed' else test['status']}: {event['title']} ({test['duration_s']:.0f} s)"
            if test["status"] == "failed":
                text += f", after the step: {test['steps'][-1] if test['steps'] else '-'}: {first_line(test['error'])}"
            run.emit("test-end", text, test=event["title"], status=test["status"], duration_s=test["duration_s"],
                     last_step=test["steps"][-1] if test["steps"] else None)
        elif kind == "error":
            errors.append(event["message"])

    code = stream(run, cmd, repo, env, on_line)
    remove_tree(temporary)
    return finish(run, code, errors, notes=[f"Playwright's own results are in {repo / 'test-results' / 'ui'}"])


def remove_tree(path):
    """Removes a directory that a killed VS Code may hold for a few seconds. On Windows rmtree removes a junction, such
    as the one to mocha in the home of VS Code, without going into it (Python 3.8+)."""
    for _ in range(10):
        shutil.rmtree(path, ignore_errors=True)
        if not path.exists():
            return
        time.sleep(1)


def first_line(text):
    return (text or "").strip().splitlines()[0][:300] if (text or "").strip() else ""


# ---------------------------------------------------------------------------------------------------- the end

def finish(run, code, errors, notes=(), busy=False):
    failed = [test for test in run.tests if test["status"] == "failed"]
    if busy:
        state, exit_code = "busy", 3
    elif run.stop_requested():
        state, exit_code = "stopped", 4
    elif failed:
        state, exit_code = "failed", 1
    elif code == 0 and run.tests:
        state, exit_code = "passed", 0
    elif code == 0:
        state, exit_code = "build-failed", 2
        errors = list(errors) + ["no test ran: does --tests match a test?"]
    else:
        state, exit_code = "build-failed", 2
    for test in run.tests:
        test.pop("started", None)
        if test["status"] == "running":
            test["status"] = "not finished"
    result = {"run_id": run.status["run_id"], "client": run.status["client"], "repo": run.status.get("repo"),
              "state": state, "exit_code": exit_code, "started_at": run.status["started_at"], "finished_at": now(),
              "duration_s": round(time.time() - run.started), "tests": run.tests,
              "build_errors": errors[:40], "output_log": str(run.dir / "output.log"), "notes": list(notes)}
    write_json(run.dir / "result.json", result)
    passed = sum(test["status"] == "passed" for test in run.tests)
    summary = {"passed": f"run passed: {passed} of {len(run.tests)} tests",
               "failed": f"run failed: {len(failed)} of {len(run.tests)} tests failed ({', '.join(t['name'] for t in failed)})",
               "stopped": "run stopped",
               "busy": "run refused: " + (first_line(errors[0]) if errors else "busy"),
               "build-failed": "run failed before the tests: " + (first_line(errors[0]) if errors else "see output.log")}[state]
    run.emit("end", f"{summary}; result: {run.dir / 'result.json'}", state=state, exit_code=exit_code)
    return exit_code


def setup_failed(run, message):
    run.emit("note", f"cannot run: {message}", message=message)
    return finish(run, 2, [message])


def busy(run, message):
    return finish(run, 3, [message], busy=True)


# ---------------------------------------------------------------------------------------------------- commands

def command_run(args):
    RUNS.mkdir(parents=True, exist_ok=True)
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace", line_buffering=True)
    holder = lock(args.client)
    if holder:
        print(f"busy: run {holder.get('run_dir')} of {args.client} is going on (pid {holder.get('pid')}); "
              f"follow it with `watch --client {args.client}` or stop it", flush=True)
        return 3
    try:
        prune(args.client, keep=2)  # and the new one makes three
        run = Run.create(args.client, args.repo or Path.cwd())
        print(run.dir, flush=True)
        (RUNS / f"{args.client}.lock").write_text(json.dumps({"pid": os.getpid(), "run_dir": str(run.dir)}), encoding="utf-8")
        return run_intellij(run, args) if args.client == "intellij" else run_vscode(run, args)
    finally:
        unlock(args.client)


def resolve_run(args):
    if args.run_dir:
        return Path(args.run_dir)
    if not args.client:
        raise SystemExit("name the run: RUN_DIR or --client intellij|vscode")
    current = RUNS / f"{args.client}.current"
    if not current.exists():
        raise SystemExit(f"no run of {args.client} yet")
    return Path(current.read_text(encoding="utf-8").strip())


def read_status(directory):
    try:
        return json.loads((directory / "status.json").read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}


def command_watch(args):
    """Prints the events of a run as they come, one line each, and ends with the run. Made for Monitor."""
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace", line_buffering=True)
    directory = resolve_run(args)
    events = directory / "events.jsonl"
    status = read_status(directory)
    where = " / ".join(filter(None, [status.get("phase"), status.get("current_test"), status.get("current_step")]))
    print(f"watching {directory.name}: {status.get('state', 'starting')}{', ' + where if where else ''}", flush=True)
    position = events.stat().st_size if events.exists() and not args.from_start else 0
    quiet_since = time.time()
    while True:
        if events.exists():
            with open(events, "rb") as stream_:
                stream_.seek(position)
                data = stream_.read()
            # Only whole lines: the run may be writing the last one
            for line in data.split(b"\n")[:-1]:
                position += len(line) + 1
                if not line.strip():
                    continue
                event = json.loads(line.decode("utf-8"))
                print(event["text"], flush=True)
                quiet_since = time.time()
                if event["event"] == "end":
                    return 0
        status = read_status(directory)
        if not status and time.time() - quiet_since > 120:
            print(f"no run in {directory}: it has no status.json", flush=True)
            return 1
        if status.get("state") not in (None, "running") or (status and not pid_alive(status.get("pid"))):
            if not (directory / "result.json").exists():
                print("the run ended without a result: its process is gone, see output.log", flush=True)
                return 1
            if status.get("state") != "running":
                return 0
        if time.time() - quiet_since > HEARTBEAT_SECONDS:
            where = " / ".join(filter(None, [status.get("phase"), status.get("current_test"), status.get("current_step")]))
            minutes = (time.time() - parse_time(status.get("step_since") or status.get("started_at"))) / 60
            print(f"still running: {where or 'starting'} (for {minutes:.0f} min)", flush=True)
            quiet_since = time.time()
        time.sleep(1)


def parse_time(text):
    try:
        return datetime.fromisoformat(text).timestamp()
    except (TypeError, ValueError):
        return time.time()


def command_status(args):
    directory = resolve_run(args)
    status = read_status(directory)
    if status.get("state") == "running" and not pid_alive(status.get("pid")):
        status["state"] = "died: the run's process is gone without a result"
    print(json.dumps(status, indent=2, ensure_ascii=False))
    return 0


def command_stop(args):
    directory = resolve_run(args)
    status = read_status(directory)
    if status.get("state") != "running":
        print(f"{directory.name} is not running: {status.get('state')}")
        return 0
    (directory / "stop-requested").write_text(now(), encoding="utf-8")
    # Killing the Gradle client makes the daemon cancel the build; TaskStop on a shell leaves the client running
    kill_tree(status.get("child_pid"))
    kill_by_path(directory / "w")
    deadline = time.time() + 120
    while pid_alive(status.get("pid")) and time.time() < deadline:
        time.sleep(1)
    print(f"stopped {directory.name}: {read_status(directory).get('state')}")
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    run = commands.add_parser("run", help="run the UI tests of a client, in the foreground")
    run.add_argument("client", choices=["intellij", "vscode"])
    run.add_argument("--repo", help="the checkout to test: the git top level of the current directory for intellij")
    run.add_argument("--tests", help="intellij: Gradle --tests pattern, such as '*java*'; vscode: Playwright -g pattern")
    run.add_argument("--env", help="intellij: environmentName, by default the one in gradle.properties")
    run.add_argument("--ide-home", help="intellij: an installed IDE of the same platform to start instead (-PuiTestIdeHome)")
    run.add_argument("--gradle-arg", action="append", help="intellij: one more Gradle argument (repeatable)")
    run.add_argument("--vscode-cache", help="vscode: where VS Code is downloaded (VSCODE_TEST_CACHE)")
    run.add_argument("--vscode-version", help="vscode: the VS Code version (VSCODE_VERSION), stable by default")
    for name, help_text in [("watch", "print the events of a run as they come, until it ends"),
                            ("status", "print where a run is now"),
                            ("stop", "stop a run, with its build and IDE")]:
        sub = commands.add_parser(name, help=help_text)
        sub.add_argument("run_dir", nargs="?")
        sub.add_argument("--client", choices=["intellij", "vscode"])
        if name == "watch":
            sub.add_argument("--from-start", action="store_true", help="print the events from the start of the run")
    args = parser.parse_args()
    return {"run": command_run, "watch": command_watch, "status": command_status, "stop": command_stop}[args.command](args)


if __name__ == "__main__":
    sys.exit(main())
