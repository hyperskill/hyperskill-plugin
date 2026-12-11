#!/usr/bin/env python3
"""Compare what hyperskill.org serves to the IDE with what the plugin supports.

Static analysis can't find code that is reachable but only runs for data the server never sends, or the data it sends
that no code handles. This script reads the public Hyperskill API anonymously (no account, no cookies), counts the
projects, stages, topics and steps by programming language, project environment and step type, and puts them next
to the plugin code that handles each of them.

Usage:
  python scripts/dead-code/hyperskill_usage.py                   # fetch what the cache lacks, then write the report
  python scripts/dead-code/hyperskill_usage.py --offline         # report from the cache only, no network
  python scripts/dead-code/hyperskill_usage.py --step-batches 60 # sample 60 random ranges of 100 step ids instead of
                                                                 # fetching all of them
  python scripts/dead-code/hyperskill_usage.py --max-requests 3000 --rate 2 --no-additional-files

What it requests (https://hyperskill.org/api, User-Agent "dead-code-analysis", --rate requests per second at most):
  projects?page=N                          the public catalog, to tell listed projects from hidden ones
  projects?ids=<100 ids>                   every project by id range, hidden and deprecated ones included
  stages?ids=<100 ids>                     every stage by id range
  steps?ids=<100 ids>                      every step by id range (about 550 requests), or a sample of the ranges
  topics?ids=<100 ids>                     every topic by id range, up to the largest topic a step belongs to
  tracks?page=N                            the tracks
  projects/<id>/additional-files/additional_files.json   the build files of each project (--no-additional-files)
Id ranges are enumerated up to the largest id known and then until a few ranges in a row are empty, so the cache
files stay the same between runs. Every response is cached gzip-compressed under
build/reports/dead-code/hyperskill-data/cache/; delete that directory, or a part of it, to fetch again. HTTP 429 and
5xx are retried with a growing delay that honors Retry-After. A full run: about 1250 requests, 90 MB, 11 minutes.

Writes to build/reports/dead-code/:
  hyperskill-usage.md        the report: server counts per language, environment and step type with the plugin code
                             for each, then plugin support the server never uses and server data the plugin lacks
  hyperskill-usage.csv       every count of the report: table,key,column,value
  hyperskill-projects.csv    one row per project: its fields and the step types of its stages

The plugin side is partly read from the sources (HyperskillLanguages, HYPERSKILL_ENVIRONMENTS, HyperskillTaskType,
QuizTask.BLOCK_NAMES, the <configurator> registrations) and partly a table in this script (FAMILIES, CANDIDATES):
which module and files handle which language, environment and step type. Line counts and the files that refer to a
class are computed from the checkout on every run, and a listed path that no longer exists is reported.
Standard library only.
"""
import argparse
import collections
import csv
import gzip
import json
import random
import re
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
ROOT = SCRIPT_DIR.parent.parent
OUT = ROOT / "build" / "reports" / "dead-code"
CACHE = OUT / "hyperskill-data" / "cache"
BASE = "https://hyperskill.org/api"
USER_AGENT = "dead-code-analysis"
BATCH = 100  # the API refuses more than 100 ids per request and pages of more than 100 items


def log(message):
    print(f"[{datetime.now():%H:%M:%S}] {message}", flush=True)


# ====================================================================================================================
# HTTP client with a disk cache
# ====================================================================================================================

class BudgetExceeded(Exception):
    pass


class Client:
    """GETs JSON from the API, at most `rate` requests per second, cached on disk by a name the caller gives."""

    def __init__(self, cache_dir, rate, max_requests, offline):
        self.cache_dir = Path(cache_dir)
        self.interval = 1.0 / rate
        self.max_requests = max_requests
        self.offline = offline
        self.requests = 0  # network requests, retries included
        self.cache_hits = 0
        self.missing = 0  # offline: responses the cache lacks
        self.downloaded = 0  # bytes on the wire
        self.last_request = 0.0

    def get(self, path, name):
        """The JSON at BASE + path; a 404 is returned as {"_status": 404}. None offline when the cache lacks it."""
        target = self.cache_dir / f"{name}.json.gz"
        if target.exists():
            self.cache_hits += 1
            with gzip.open(target, "rt", encoding="utf-8") as file:
                return json.load(file)
        if self.offline:
            self.missing += 1
            return None
        data = self._fetch(path)
        target.parent.mkdir(parents=True, exist_ok=True)
        temporary = target.with_name(target.name + ".tmp")
        with gzip.open(temporary, "wt", encoding="utf-8") as file:
            json.dump(data, file, ensure_ascii=False)
        temporary.replace(target)
        return data

    def _fetch(self, path):
        url = BASE + path
        delay = 5.0
        for attempt in range(7):
            if self.requests >= self.max_requests:
                raise BudgetExceeded(f"the request budget of {self.max_requests} is used up")
            wait = self.last_request + self.interval - time.monotonic()
            if wait > 0:
                time.sleep(wait)
            self.last_request = time.monotonic()
            self.requests += 1
            request = urllib.request.Request(url, headers={
                "Accept": "application/json", "Accept-Encoding": "gzip", "User-Agent": USER_AGENT,
            })
            retry_after = None
            try:
                with urllib.request.urlopen(request, timeout=120) as response:
                    body = response.read()
                    self.downloaded += len(body)
                    if response.headers.get("Content-Encoding") == "gzip":
                        body = gzip.decompress(body)
                    return json.loads(body)
            except urllib.error.HTTPError as error:
                if error.code == 404:
                    return {"_status": 404}
                if error.code != 429 and error.code < 500:
                    raise RuntimeError(f"GET {url[:200]}: HTTP {error.code} {error.read()[:300]!r}") from error
                retry_after = error.headers.get("Retry-After")
                problem = f"HTTP {error.code}"
            except (urllib.error.URLError, TimeoutError, ConnectionError, json.JSONDecodeError) as error:
                problem = repr(error)
            pause = float(retry_after) if retry_after and retry_after.isdigit() else delay
            log(f"  {problem} for {url[:120]}..., retry {attempt + 1} in {pause:.0f} s")
            time.sleep(pause)
            delay = min(delay * 2, 300)
        raise RuntimeError(f"GET {url[:200]}: gave up after retries")


# ====================================================================================================================
# Fetching
# ====================================================================================================================

def fetch_range(client, kind, first):
    """Items of `kind` with ids first..first+99, or None offline when the cache lacks them."""
    ids = ",".join(str(i) for i in range(first, first + BATCH))
    name = f"{kind}/ids-{first:06d}-{first + BATCH - 1:06d}"
    data = client.get(f"/{kind}?ids={ids}&page_size={BATCH}", name)
    return None if data is None else data.get(kind, [])


def fetch_by_ranges(client, kind, known_max, empty_ranges_to_stop, transform=lambda item: item):
    """Every item of `kind`, by id ranges up to known_max and then until `empty_ranges_to_stop` empty ranges in a row."""
    items = {}
    first, empty = 1, 0
    while first <= known_max or empty < empty_ranges_to_stop:
        batch = fetch_range(client, kind, first)
        if batch is None:  # offline and not cached
            if first > known_max:
                break
        else:
            for item in batch:
                items[item["id"]] = transform(item)
            empty = 0 if batch else empty + 1
            if batch:
                known_max = max(known_max, max(item["id"] for item in batch))
        if (first // BATCH) % 100 == 99:
            log(f"  {kind}: ids up to {first + BATCH - 1}, {len(items)} found, {client.requests} requests")
        first += BATCH
    return items


def fetch_pages(client, kind):
    items, page = [], 1
    while True:
        data = client.get(f"/{kind}?page={page}&page_size={BATCH}", f"{kind}-list/page-{page:04d}")
        if data is None:
            break
        items.extend(data.get(kind, []))
        if not data.get("meta", {}).get("has_next"):
            break
        page += 1
    return items


def sample_steps(client, batches, seed, known_max):
    """Steps of `batches` random id ranges up to the largest step id: a cluster sample, as ids are created in runs."""
    top = known_max
    while fetch_range(client, "steps", top - top % BATCH + 1):
        top += BATCH * 10
    ranges = list(range(1, top + 1, BATCH))
    chosen = sorted(random.Random(seed).sample(ranges, min(batches, len(ranges))))
    steps = {}
    for first in chosen:
        for step in fetch_range(client, "steps", first) or []:
            steps[step["id"]] = summarize_step(step)
    return steps, {"ranges": len(chosen), "of": len(ranges)}


def fetch_all(client, args):
    data = {"complete": True, "step_sample": None, "listed_projects": set(), "projects": {}, "stages": {},
            "steps": {}, "topics": {}, "tracks": [], "additional_files": {}}
    try:
        log("projects: the public catalog")
        data["listed_projects"] = {p["id"] for p in fetch_pages(client, "projects")}
        log("projects: every id")
        data["projects"] = fetch_by_ranges(client, "projects", max(data["listed_projects"], default=0), 3)
        log(f"  {len(data['projects'])} projects, {len(data['listed_projects'])} of them in the catalog")

        log("stages")
        stage_ids = [s for p in data["projects"].values() for s in p.get("stages_ids") or []]
        data["stages"] = fetch_by_ranges(client, "stages", max(stage_ids, default=0), 2)
        log(f"  {len(data['stages'])} stages")

        log("steps")
        known_max = max([s["step"] for s in data["stages"].values() if s.get("step")], default=0)
        if args.step_batches:
            data["steps"], data["step_sample"] = sample_steps(client, args.step_batches, args.seed, known_max)
        else:
            data["steps"] = fetch_by_ranges(client, "steps", known_max, 10, summarize_step)
        log(f"  {len(data['steps'])} steps")

        log("topics")
        topic_ids = [s["topic"] for s in data["steps"].values() if s["topic"]]
        data["topics"] = fetch_by_ranges(client, "topics", max(topic_ids, default=0), 2)
        log(f"  {len(data['topics'])} topics")

        log("tracks")
        data["tracks"] = fetch_pages(client, "tracks")
        log(f"  {len(data['tracks'])} tracks")

        if not args.no_additional_files:
            log("additional files of the projects")
            for project in sorted(data["projects"].values(), key=lambda p: p["id"]):
                if not project.get("ide_files"):
                    continue
                files = client.get(f"/projects/{project['id']}/additional-files/additional_files.json",
                                   f"additional-files/project-{project['id']:05d}")
                if files is not None and "_status" not in files:
                    data["additional_files"][project["id"]] = [f.get("name", "") for f in
                                                               files.get("additional_files") or []]
            log(f"  {len(data['additional_files'])} projects")
    except BudgetExceeded as error:
        log(f"STOPPED: {error}; the report uses what was fetched")
        data["complete"] = False
    return data


def summarize_step(step):
    """The fields of a step the report uses; the rest (texts, files) is dropped right away to save memory."""
    block = step.get("block") if isinstance(step.get("block"), dict) else {}
    options = block.get("options") if isinstance(block.get("options"), dict) else {}
    name = block.get("name") or "(none)"
    code_templates = options.get("code_templates")  # some old steps have the string "None"
    return {
        "id": step["id"],
        "block": name,
        "type": step.get("type") or "",
        "topic": step.get("topic"),
        "project": step.get("project"),
        "stage": step.get("stage"),
        "deprecated": bool(step.get("is_deprecated")),
        "ide_compatible": bool(step.get("is_ide_compatible")),
        "ide_mode": "ide" in (step.get("modes") or []),
        "remote_tested": bool(step.get("is_remote_tested")),
        "check_profile": step.get("check_profile") or "",
        "framework": step.get("framework") or "",
        "task_type": (options.get("task_type") or "(none)") if name == "pycharm" else "",
        "lesson_type": (options.get("lesson_type") or "") if name == "pycharm" else "",
        "code_languages": sorted(code_templates) if isinstance(code_templates, dict) else [],
        "options_language": options.get("language") or "",
    }


# ====================================================================================================================
# The plugin side
# ====================================================================================================================

# Language families: how the server's language values (project.language, topic.programming_language, the keys of a
# code step's code_templates) are grouped, and the plugin code for each family
FAMILY_PATTERNS = [
    (r"python[\d.]*", "Python"), (r"java\d*", "Java"), (r"kotlin[\d.]*", "Kotlin"), (r"scala\d*", "Scala"),
    (r"go(lang)?[\d.]*", "Go"), (r"(javascript|js|node(js)?)[\d.]*", "JavaScript"), (r"typescript|ts", "TypeScript"),
    (r"shell|bash|sh", "Shell"), (r"(c\+\+|cpp)[\d.]*", "C++"), (r"c\d*", "C"), (r"unity|c#|csharp|cs", "C#"),
    (r"rust[\d.]*", "Rust"), (r"php[\d.]*", "PHP"), (r"sql|mysql|postgres(ql)?|sqlite\d*", "SQL"),
    (r"r", "R"), (r"swift[\d.]*", "Swift"), (r"dart[\d.]*", "Dart"), (r"haskell[\d.]*", "Haskell"),
    (r"ruby[\d.]*", "Ruby"), (r"", "(none)"),
]

# The plugin's language ids (Language#getID, EduFormatNames) and the module of each; a family that is missing here
# has no plugin code at all
FAMILIES = {
    "Python": {"language_id": "Python", "modules": ["intellij-plugin/hs-Python"]},
    "Java": {"language_id": "JAVA", "modules": ["intellij-plugin/hs-Java"]},
    "Kotlin": {"language_id": "kotlin", "modules": ["intellij-plugin/hs-Kotlin"]},
    "Scala": {"language_id": "Scala", "modules": ["intellij-plugin/hs-Scala"]},
    "Go": {"language_id": "go", "modules": ["intellij-plugin/hs-Go"]},
    "JavaScript": {"language_id": "JavaScript", "modules": ["intellij-plugin/hs-JavaScript"]},
    "Shell": {"language_id": "Shell Script", "modules": ["intellij-plugin/hs-Shell"]},
    "C++": {"language_id": "ObjectiveC", "modules": ["intellij-plugin/hs-Cpp"]},
    "C#": {"language_id": "C#", "modules": ["intellij-plugin/hs-CSharp"]},
    "Rust": {"language_id": "Rust", "modules": ["intellij-plugin/hs-Rust"]},
    "PHP": {"language_id": "PHP", "modules": ["intellij-plugin/hs-Php"]},
    "SQL": {"language_id": "SQL", "modules": ["intellij-plugin/hs-sql"]},
    "Plain text": {"language_id": "TEXT", "modules": []},
}
SHARED_MODULES = {"intellij-plugin/hs-jvm-core": "Java, Kotlin, Scala and the SQL module (Gradle, JUnit)"}

SOURCE_ROOTS = ["hs-edu-format", "intellij-plugin"]
SKIP_DIRS = {"build", ".gradle", ".git", ".idea", ".intellijPlatform", ".kotlin", "node_modules", ".claude",
             ".codegraph", "testUi", "testUiResources"}
SOURCE_SUFFIXES = {".kt", ".java", ".xml", ".js", ".css", ".ft", ".properties", ".py", ".html", ".kts", ".svg"}
CODE_SUFFIXES = {".kt", ".java"}


def family_of(value):
    value = (value or "").strip().lower()
    for pattern, family in FAMILY_PATTERNS:
        if re.fullmatch(pattern, value):
            return family
    return value


class Sources:
    """The checkout: line counts, the files that refer to a name, and the values the plugin hard-codes."""

    def __init__(self, root):
        self.root = root
        self.files = {}  # relative path -> text
        for top in SOURCE_ROOTS:
            for path in (root / top).rglob("*"):
                rel = path.relative_to(root).as_posix()
                if set(rel.split("/")[:-1]) & SKIP_DIRS or not path.is_file() or path.suffix not in SOURCE_SUFFIXES:
                    continue
                self.files[rel] = path.read_text(encoding="utf-8", errors="replace")
        self.missing = []  # paths of the tables in this script that don't exist

    @staticmethod
    def is_test(rel):
        return "/testSrc/" in rel or "/testResources/" in rel

    def lines(self, rel):
        return self.files[rel].count("\n") + (0 if self.files[rel].endswith("\n") else 1)

    def expand(self, paths):
        """The source files under the given files and directories, main and test ones apart."""
        main, test = [], []
        for path in paths:
            matched = [rel for rel in self.files if rel == path or rel.startswith(path.rstrip("/") + "/")]
            if not matched:
                self.missing.append(path)
            for rel in matched:
                (test if self.is_test(rel) else main).append(rel)
        return sorted(set(main)), sorted(set(test))

    def size(self, paths):
        main, test = self.expand(paths)
        code = [rel for rel in main if Path(rel).suffix in CODE_SUFFIXES]
        return {"main_files": len(main), "main_lines": sum(map(self.lines, main)),
                "code_lines": sum(map(self.lines, code)),
                "test_files": len(test), "test_lines": sum(map(self.lines, test)), "main": main, "test": test}

    def referring(self, names, exclude=()):
        """Main source files outside `exclude` that mention one of `names` as a word: what removing them touches."""
        pattern = re.compile(r"\b(" + "|".join(map(re.escape, names)) + r")\b")
        excluded = set(exclude)
        return sorted(rel for rel, text in self.files.items()
                      if rel not in excluded and not self.is_test(rel) and Path(rel).suffix in CODE_SUFFIXES | {".xml"}
                      and pattern.search(text))

    def declaration(self, suffix, name):
        """(file, first line, line count) of the declaration of `name` in the main source ending with `suffix`."""
        files = [rel for rel in self.files if rel.endswith(suffix) and not self.is_test(rel)]
        for rel in files:
            lines = self.files[rel].splitlines()
            for index, line in enumerate(lines):
                if not re.search(rf"\b(class|object|interface|fun|val|var)\s+(\w+\.)?{re.escape(name)}\b", line):
                    continue
                start = index
                while start > 0 and lines[start - 1].strip().startswith(("@", "*", "/**", "//")):
                    start -= 1
                depth, end, opened = 0, index, False
                indent = len(line) - len(line.lstrip())
                for current in range(index, len(lines)):
                    text = lines[current]
                    if not opened and current > index and (not text.strip() or len(text) - len(text.lstrip()) <= indent
                                                           and not text.lstrip().startswith(")")):
                        break  # a declaration without a body ends before the next line at its indentation
                    depth += lines[current].count("{") - lines[current].count("}")
                    opened = opened or "{" in lines[current]
                    end = current
                    if opened and depth <= 0:
                        break
                return rel, start + 1, end - start + 1
        self.missing.append(f"{suffix}#{name}")
        return None

    def find_file(self, suffix):
        found = [rel for rel in self.files if rel.endswith(suffix)]
        if not found:
            self.missing.append(suffix)
        return self.files[found[0]] if found else ""

    # ---- values hard-coded in the plugin ----

    def hyperskill_languages(self):
        """HyperskillLanguages: [(entry, language id, language name, request language)]."""
        text = self.find_file("/stepik/hyperskill/HyperskillLanguages.kt")
        constants = self.edu_format_names()
        entries = []
        for match in re.finditer(r"^\s*([A-Z0-9_]+)\(([^,()]+),\s*\"([^\"]*)\"\)\s*(\{.*?\n\s*\})?", text, re.M | re.S):
            entry, language_id, name, body = match.groups()
            language_id = language_id.strip()
            language_id = constants.get(language_id.split(".")[-1], language_id.strip('"'))
            request = re.search(r"requestLanguage:\s*String\s*=\s*\"([^\"]+)\"", body or "")
            entries.append((entry, language_id, name, request.group(1) if request else name))
        return entries

    def edu_format_names(self):
        text = self.find_file("/courseFormat/EduFormatNames.kt")
        return dict(re.findall(r"const val (\w+)\s*=\s*\"([^\"]*)\"", text))

    def hyperskill_environments(self):
        text = self.find_file("/stepik/hyperskill/HyperskillNames.kt")
        match = re.search(r"HYPERSKILL_ENVIRONMENTS\s*=\s*mapOf\((.*?)\)\n", text, re.S)
        edu_names = dict(re.findall(r"const val (\w+)\s*=\s*\"([^\"]*)\"", self.find_file("/learning/EduNames.kt")))
        return {key: edu_names.get(value, value) for key, value in
                re.findall(r"\"([^\"]+)\"\s+to\s+EduNames\.(\w+)", match.group(1) if match else "")}

    def task_types(self):
        """HyperskillTaskType: entry -> block name."""
        text = self.find_file("/courseFormat/hyperskill/HyperskillTaskType.kt")
        constants = {"CODE_TASK_TYPE": "code", "PYCHARM_TASK_TYPE": "pycharm", "REMOTE_EDU_TASK_TYPE": "remote_edu"}
        result = {}
        for entry, value in re.findall(r"^\s*([A-Z_]+)\(([^,]+),", text, re.M):
            value = value.strip()
            result[entry] = value.strip('"') if value.startswith('"') else constants.get(value, value)
        return result

    def quiz_block_names(self):
        text = self.find_file("/courseFormat/tasks/QuizTask.kt")
        match = re.search(r"BLOCK_NAMES:\s*Set<String>\s*=\s*setOf\((.*?)\)", text, re.S)
        types = self.task_types()
        return {types.get(entry, entry) for entry in re.findall(r"HyperskillTaskType\.(\w+)\.type", match.group(1))} \
            if match else set()

    def configurators(self):
        """The <configurator> registrations: [{language, courseType, environment, implementationClass, os, file}]."""
        result = []
        for rel, text in self.files.items():
            if not rel.endswith(".xml") or self.is_test(rel):
                continue
            for tag in re.findall(r"<configurator\b(.*?)/>", text, re.S):
                attributes = dict(re.findall(r"(\w+)=\"([^\"]*)\"", tag))
                result.append({"language": attributes.get("language", ""),
                               "courseType": attributes.get("courseType", "PyCharm"),
                               "environment": attributes.get("environment", ""),
                               "class": attributes.get("implementationClass", "").split(".")[-1],
                               "os": attributes.get("os", ""), "file": rel})
        return result


# Plugin support whose use depends on server data, or that no Hyperskill course can reach. Each candidate says how
# many server items use it (all and live), whether a Hyperskill course can reach it at all, the files that would go
# whole (`paths`), the declarations inside other files that would go (`parts`: file suffix and name, measured by brace
# matching) and the names whose other uses would need an edit (`refs`: listed, not counted).
def candidates(stats):
    p, s = stats.projects, stats.steps
    core = "intellij-plugin/hs-core/src/org/hyperskill/academy/learning"
    fmt = "hs-edu-format/src/org/hyperskill/academy/learning/courseFormat"
    cpp = "intellij-plugin/hs-Cpp"
    result = []

    def live(items):
        return [x for x in items if x["live"]]

    def counts(items, what):
        return f"{len(items)} {what} ({len(live(items))} live)"

    def env_projects(*envs):
        return [x for x in p.values() if x["environment"].lower() in envs]

    def add(key, title, items, server_text, reachable, reach_text, certainty, note="", paths=(), parts=(), refs=(),
            thin=False):
        result.append({"key": key, "title": title, "all": len(items), "live": len(live(items)),
                       "server_text": server_text, "reachable": reachable, "reach_text": reach_text,
                       "paths": list(paths), "parts": list(parts), "refs": list(refs), "certainty": certainty,
                       "note": note, "thin": thin})

    # ---- languages ----
    for family, extra in (("Rust", [f"{core}/compatibility/RsCourseCompatibilityProvider.kt"]),
                          ("PHP", [f"{core}/compatibility/PhpCourseCompatibilityProvider.kt"]),
                          ("SQL", [f"{core}/compatibility/SqlGradleCourseCompatibilityProvider.kt"])):
        projects = [x for x in p.values() if family_of(x["language"]) == family]
        steps = [x for x in s.values() if family in x["families"]]
        note = ""
        if family == "Rust":
            note = ("Its other entries, RustRover's `learn.openCourseHandler` (RsOpenCourseHandler) and an internal "
                    "action, reopen the Marketplace course 16631 from CoursesStorage, where only Hyperskill courses "
                    "get. The steps are old ones with templates in many languages.")
        if family == "PHP":
            note = "The steps are old ones with templates in many languages."
        if family == "SQL":
            ide = [x for x in projects if x["stage_blocks"].get("pycharm:edu") and not x["deprecated"]]
            note = ("`sql` steps are QuizTasks of hs-core and don't use this module. The server has "
                    f"{len(ide)} live `sql` projects with `pycharm` stages ("
                    + ", ".join(f"{x['id']} {x.get('title', '')!r}{' in the catalog' if x['listed'] else ''}"
                                for x in ide)
                    + "); their files are `.sql` with Python tests (`hyperskill_python`), and the plugin refuses them "
                      "as an unsupported language. Supporting them would mean a `sql` HyperskillLanguages entry, "
                      "probably on the Python side, not this Gradle-based module.")
        add(f"language-{family.lower()}", f"{family} language module ({', '.join(FAMILIES[family]['modules'])})",
            projects + steps, counts(projects, "projects") + ", " + counts(steps, "steps in the language"),
            False, "no: HyperskillLanguages has no entry for it, so no Hyperskill project or problem opens with it",
            "high", note, paths=FAMILIES[family]["modules"] + extra)

    for family in sorted(stats.accepted_families):
        if family not in FAMILIES or not FAMILIES[family]["modules"]:
            continue
        projects = [x for x in p.values() if family_of(x["language"]) == family]
        steps = [x for x in s.values() if x["kind"] == "topic" and stats.topic_family.get(x["topic"]) == family]
        catalog = sum(1 for x in live(projects) if x["listed"])
        if catalog > 1:
            continue
        add(f"language-{family.lower()}-few", f"{family} language module ({', '.join(FAMILIES[family]['modules'])})",
            projects + steps,
            counts(projects, "projects") + f", {catalog} in the catalog; " + counts(steps, "topic steps in the language"),
            True, "yes", "low",
            "Few projects, but the problems of its topics open in a course of this language."
            if len(live(steps)) >= 100 else "Next to no topic uses the language: these projects are what keeps the "
                                            "module, and removing it drops them from the IDE.",
            paths=FAMILIES[family]["modules"], thin=len(live(steps)) < 100)

    # ---- environments ----
    add("cpp-gtest-catch", "C++ `GoogleTest` and `Catch` environments",
        env_projects("googletest", "catch"), counts(env_projects("googletest", "catch"), "projects"),
        False, "no: HYPERSKILL_ENVIRONMENTS has neither, any other value fails as \"Unsupported environment\"", "high",
        "Their <configurator> and <compatibilityProvider> lines in hs-Cpp.xml go too; CppCourseBuilders.kt and "
        "CppTemplates.kt keep only the plain variant.",
        paths=[f"{cpp}/branches/{v}/src/org/hyperskill/academy/cpp/checker/{name}.kt"
               for v in ("252", "253", "261", "262", "263") for name in ("CppCatchEduTaskChecker", "CppGEduTaskChecker")]
        + [f"{cpp}/src/org/hyperskill/academy/cpp/compatibility/CppCatchCourseCompatibilityProvider.kt",
           f"{cpp}/src/org/hyperskill/academy/cpp/compatibility/CppGTestCourseCompatibilityProvider.kt"]
        + [f"{cpp}/resources/fileTemplates/internal/{name}" for name in (
            "catch.CMakeLists.txt.ft", "catch.cmake.catch.cmake.ft", "catch.cmake.utils.cmake.ft", "catch.test.cpp.ft",
            "gtest.CMakeLists.txt.ft", "gtest.cmake.googletest-download.cmake.ft", "gtest.cmake.googletest.cmake.ft",
            "gtest.cmake.utils.cmake.ft", "gtest.test.cpp.ft")],
        parts=[("/cpp/CppCourseBuilders.kt", "CppGTestCourseBuilder"), ("/cpp/CppCourseBuilders.kt", "CppCatchCourseBuilder")],
        refs=["CppCatchConfigurator", "CppGTestConfigurator", "CppGTestCourseBuilder", "CppCatchCourseBuilder"])

    add("scala-sbt", "Scala `sbt` environment", env_projects("sbt"), counts(env_projects("sbt"), "projects"),
        False, "no: HYPERSKILL_ENVIRONMENTS has no sbt", "high",
        "Hyperskill Scala projects use ScalaHyperskillConfigurator on top of ScalaGradleConfigurator.",
        paths=["intellij-plugin/hs-Scala/src/org/hyperskill/academy/scala/sbt",
               f"{core}/compatibility/ScalaSbtCourseCompatibilityProvider.kt",
               "intellij-plugin/hs-Scala/testSrc/org/hyperskill/academy/scala/coursecreator/ScalaSbtFileAttributesTest.kt"]
        + [f"intellij-plugin/hs-Scala/resources/fileTemplates/internal/{name}"
           for name in ("build.sbt.ft", "build.properties.ft", "task-build.sbt.ft")],
        refs=["ScalaSbtConfigurator", "ScalaSbtCourseCompatibilityProvider"])

    add("stepik-registrations", "<configurator> registrations for the `Stepik` course type and the Scala `Gradle` "
        "environment", [], "the server serves Hyperskill courses only", False,
        "no: a Hyperskill course takes its own course type or, as a fallback, `PyCharm` with the same environment",
        "high", "XML lines only; the classes stay, the Hyperskill configurators wrap them.")

    android = env_projects("android")
    android_steps = [x for x in s.values() if x["framework"].lower() == "android"]
    add("android", "Android environment (`android` projects, steps with `framework: Android`)",
        android + android_steps,
        counts(android, "projects") + f", {sum(1 for x in android if x['listed'])} in the catalog; "
        + counts(android_steps, "steps") + f" ({', '.join(sorted({x['kind'] for x in android_steps}))})",
        False, "no: `android` maps to `Android`, but no configurator is registered for it, so neither a project nor a "
        "problems course can be created; outside Android Studio it is refused even before", "medium",
        f"The server has the data, but the plugin can't open it in any IDE: either these leftovers go, or Android "
        f"support comes back (see the second list). The projects are hidden: "
        f"{sum(1 for x in android if 'deprecated' in x.get('title', '').lower())} of {len(android)} are titled "
        f"\"(Deprecated)\", readiness {', '.join(sorted({str(x.get('readiness')) for x in android}))}, none in the "
        f"catalog; the live steps are `code` steps of Mobile topics.",
        paths=[f"{core}/compatibility/AndroidCourseCompatibilityProvider.kt",
               "intellij-plugin/hs-core/resources/icons/org/hyperskill/academy/expui/language/logoAndroid.svg",
               "intellij-plugin/hs-core/resources/icons/org/hyperskill/academy/expui/language/logoAndroid_dark.svg",
               "intellij-plugin/hs-core/resources/icons/org/hyperskill/academy/learning/AndroidLogo.svg",
               "intellij-plugin/hs-localization/resources/localization/ja/messages/EduAndroidBundle.properties",
               "intellij-plugin/hs-localization/resources/localization/ko/messages/EduAndroidBundle.properties",
               "intellij-plugin/hs-localization/resources/localization/zh/CN/messages/EduAndroidBundle.properties"],
        parts=[("/courseGeneration/HyperskillOpenInIdeRequestHandler.kt", "hasAndroidEnvironment")],
        refs=["AndroidCourseCompatibilityProvider", "hasAndroidEnvironment", "ANDROID"])

    # ---- task types ----
    for task_type, paths, refs in (
            ("output", [f"{fmt}/tasks/OutputTask.kt", f"{core}/checker/OutputTaskChecker.kt"], ["OutputTask"]),
            ("ide", [f"{fmt}/tasks/IdeTask.kt", f"{core}/checker/IdeTaskChecker.kt"], ["IdeTask"])):
        items = [x for x in s.values() if x["block"] == "pycharm" and x["task_type"] == task_type]
        add(f"task-type-{task_type}", f"`pycharm` steps with task_type `{task_type}`", items,
            counts(items, "steps"), True, "yes, through StepikTaskBuilder.pluginTaskTypes", "medium",
            "No step of the server has it, deprecated ones included, so no learner's course on disk should have it "
            "either; the YAML and JSON readers (YamlDeserializer, LocalEduCourseMixins) name the class too.",
            paths=paths, refs=refs)

    unsupported = [x for x in s.values() if x["block"] not in stats.supported_blocks]
    add("unsupported-task", "UnsupportedTask (blocks the plugin doesn't know)", unsupported,
        counts(unsupported, "steps") + ": " + ", ".join(
            f"{name} {n}" for name, n in collections.Counter(x["block"] for x in unsupported).most_common()),
        True, "yes, for any block outside the supported set", "low",
        "A fallback for block types the server may add; no live step needs it today.",
        paths=[f"{fmt}/tasks/UnsupportedTask.kt"], parts=[("/stepik/hyperskill/HyperskillUtils.kt",
                                                           "getUnsupportedTaskDescriptionText")],
        refs=["UnsupportedTask", "UNSUPPORTED_TASK_TYPE", "getUnsupportedTaskDescriptionText"])

    video = [x for x in s.values() if x["block"] == "video"]
    add("video", "`video` block options (Step.video, Video, UrlsMap)", video, counts(video, "steps"), True,
        "yes, the step becomes an UnsupportedTask; the video options are parsed and never used", "medium",
        parts=[("/learning/stepik/StepikSteps.kt", "Video"), ("/learning/stepik/StepikSteps.kt", "UrlsMap")],
        refs=["Video", "UrlsMap"])

    add("plain-text", "Plain text language (`TEXT`: PlainTextConfigurator, PlainTextHyperskillConfigurator)", [],
        "the server never sends the language TEXT; HyperskillLanguages calls it \"needed for tests\"", False,
        "only from tests and development", "low",
        "Many hs-core tests build their courses in this language: removing it means moving them to a real one.",
        paths=[f"{core}/configuration/PlainTextConfigurator.kt", f"{core}/configuration/PlainTextTaskCheckerProvider.kt",
               f"{core}/stepik/hyperskill/PlainTextHyperskillConfigurator.kt"],
        refs=["PlainTextConfigurator", "PlainTextHyperskillConfigurator", "PlainTextTaskCheckerProvider"])

    # ---- checked, and in use ----
    remote = [x for x in s.values() if x["block"] == "pycharm" and x["remote_tested"]]
    add("remote-edu", "Remote-tested `pycharm` steps (RemoteEduTask)", remote, counts(remote, "steps"), True, "yes",
        "-")
    for block in sorted(stats.quiz_blocks):
        items = [x for x in s.values() if x["block"] == block]
        add(f"block-{block}", f"`{block}` steps (QuizTask)", items, counts(items, "steps"), True, "yes", "-")
    for environment in sorted(set(stats.environments) - {"android"}):
        items = env_projects(environment)
        add(f"environment-{environment}", f"`{environment}` environment", items, counts(items, "projects"), True,
            "yes", "-")

    for c in result:
        c["group"] = "unused" if not c["reachable"] or c["live"] == 0 else "thin" if c["thin"] else "used"
    return result


# ====================================================================================================================
# Analysis
# ====================================================================================================================

class Stats:
    def __init__(self, data, sources):
        self.data = data
        self.sources = sources
        self.hs_languages = sources.hyperskill_languages()
        self.request_languages = {request: language_id for _, language_id, _, request in self.hs_languages}
        self.environments = sources.hyperskill_environments()
        self.task_types = sources.task_types()
        self.quiz_blocks = sources.quiz_block_names()
        self.supported_blocks = {"code", "pycharm", "text"} | self.quiz_blocks
        self.configurators = sources.configurators()
        id_to_family = {v["language_id"]: k for k, v in FAMILIES.items()}
        self.accepted_families = {id_to_family.get(language_id, language_id) for _, language_id, _, _ in self.hs_languages}

        self.topics = data["topics"]
        self.projects = {}
        for project in data["projects"].values():
            language = project.get("language") or ""
            self.projects[project["id"]] = dict(
                project, language=language, environment=project.get("environment") or "",
                listed=project["id"] in data["listed_projects"], deprecated=bool(project.get("is_deprecated")),
                live=not project.get("is_deprecated"),
                ide_language=language in self.request_languages, stage_blocks=collections.Counter(),
                check_profiles=collections.Counter())
        stage_steps = {stage["step"]: stage for stage in data["stages"].values() if stage.get("step")}

        # The language of a topic: its own, else the language group it is in ("Programming languages > Kotlin"),
        # else the most common one of its code steps
        topic_code = collections.defaultdict(collections.Counter)
        for step in data["steps"].values():
            if step["topic"]:
                for language in step["code_languages"]:
                    topic_code[step["topic"]][family_of(language)] += 1
        known = set(FAMILIES) | {family for _, family in FAMILY_PATTERNS}
        self.topic_family = {}
        for topic_id, topic in self.topics.items():
            own = family_of(topic.get("programming_language"))
            groups = [family_of(self.topics[a].get("title")) for a in topic.get("hierarchy") or [] if a in self.topics]
            group = next((g for g in groups if g in known and g != "(none)"), None)
            code = topic_code.get(topic_id)
            self.topic_family[topic_id] = own if own != "(none)" else group or (
                code.most_common(1)[0][0] if code else "(none)")

        self.steps = {}
        for step in data["steps"].values():
            stage = stage_steps.get(step["id"])
            project_id = step["project"] or (stage or {}).get("project")
            project = self.projects.get(project_id)
            topic = self.topics.get(step["topic"]) if step["topic"] else None
            in_project = project is not None and (stage is not None or step["stage"] is not None)
            if in_project:
                kind = "project"
                families = {family_of(project["language"])}
                live = not step["deprecated"] and not project["deprecated"]
                project["stage_blocks"][step["block"] + (f":{step['task_type']}" if step["task_type"] else "")] += 1
                if step["check_profile"]:
                    project["check_profiles"][step["check_profile"]] += 1
            elif step["topic"]:
                kind = "topic"
                families = {self.topic_family.get(step["topic"], "(none)")}
                live = not step["deprecated"] and topic is not None and not topic.get("is_deprecated") \
                    and topic.get("enabled", True)
            else:
                kind = "other"
                families = set()
                live = False
            families |= {family_of(language) for language in step["code_languages"]}
            self.steps[step["id"]] = dict(step, kind=kind, in_project=in_project, families=families, live=live)

    # ---- tables ----

    def overview(self):
        p, s = self.projects.values(), self.steps.values()
        topics = self.topics.values()
        rows = [
            ("projects", "all ids", len(self.projects)),
            ("projects", "in the public catalog", sum(1 for x in p if x["listed"])),
            ("projects", "not deprecated", sum(1 for x in p if not x["deprecated"])),
            ("projects", "use_ide", sum(1 for x in p if x.get("use_ide"))),
            ("projects", "is_ide_required", sum(1 for x in p if x.get("is_ide_required"))),
            ("projects", "language the plugin accepts", sum(1 for x in p if x["ide_language"])),
            ("projects", "language the plugin accepts, not deprecated",
             sum(1 for x in p if x["ide_language"] and not x["deprecated"])),
            ("stages", "all", len(self.data["stages"])),
            ("topics", "all ids up to the largest one a step uses", len(self.topics)),
            ("topics", "not deprecated, enabled", sum(1 for t in topics if not t.get("is_deprecated") and t.get("enabled", True))),
            ("steps", "all", len(self.steps)),
            ("steps", "in project stages", sum(1 for x in s if x["kind"] == "project")),
            ("steps", "in topics", sum(1 for x in s if x["kind"] == "topic")),
            ("steps", "in topics, live (step and topic not deprecated)", sum(1 for x in s if x["kind"] == "topic" and x["live"])),
            ("steps", "in neither", sum(1 for x in s if x["kind"] == "other")),
            ("steps", "marked is_ide_compatible", sum(1 for x in s if x["ide_compatible"])),
            ("steps", "deprecated", sum(1 for x in s if x["deprecated"])),
        ]
        return rows

    def languages(self):
        rows = collections.defaultdict(lambda: collections.Counter())
        values = collections.defaultdict(set)
        for x in self.projects.values():
            family = family_of(x["language"])
            values[family].add(f"project:{x['language'] or '(empty)'}")
            rows[family]["projects"] += 1
            rows[family]["projects live"] += not x["deprecated"]
            rows[family]["projects listed"] += x["listed"]
            rows[family]["stages"] += len(x.get("stages_ids") or [])
        for topic_id, topic in self.topics.items():
            family = self.topic_family[topic_id]
            if topic.get("programming_language"):
                values[family].add(f"topic:{topic['programming_language']}")
            rows[family]["topics"] += 1
        for x in self.steps.values():
            if x["kind"] == "topic":
                family = self.topic_family.get(x["topic"], "(none)")
                rows[family]["topic steps"] += 1
                rows[family]["topic steps live"] += x["live"]
            for language in x["code_languages"]:
                family = family_of(language)
                values[family].add(f"code:{language}")
                rows[family]["code steps"] += 1
                rows[family]["code steps live"] += x["live"]
        return rows, values

    def project_environments(self):
        counter = collections.Counter()
        for x in self.projects.values():
            counter[(x["language"] or "(empty)", x["environment"] or "(empty)", "live" if not x["deprecated"] else "deprecated")] += 1
        return counter

    def blocks(self):
        rows = collections.defaultdict(collections.Counter)
        for x in self.steps.values():
            row = rows[x["block"]]
            row[x["kind"]] += 1
            row[x["kind"] + " live"] += x["live"]
            row["ide_compatible"] += x["ide_compatible"]
            row["all"] += 1
        return rows

    def stage_task_types(self):
        rows = collections.defaultdict(collections.Counter)
        for x in self.steps.values():
            if x["in_project"] and x["block"] == "pycharm":
                key = (x["task_type"], "remote" if x["remote_tested"] else "local")
                rows[key]["all"] += 1
                rows[key]["live"] += x["live"]
                project = self.projects.get(x["project"]) or {}
                rows[key][family_of(project.get("language"))] += 1
        return rows

    def field_values(self, field, only=lambda x: True):
        counter = collections.Counter()
        for x in self.steps.values():
            if only(x):
                counter[x[field] or "(empty)"] += 1
        return counter

    def build_files(self):
        """Per language family, how many projects have each additional file name (directories cut)."""
        result = collections.defaultdict(collections.Counter)
        for project_id, names in self.data["additional_files"].items():
            project = self.projects.get(project_id)
            if not project:
                continue
            family = family_of(project["language"])
            for name in {n.split("/")[-1] for n in names}:
                result[family][name] += 1
            result[family]["(projects)"] += 1
        return result


# ====================================================================================================================
# The report
# ====================================================================================================================

def md_table(header, rows):
    lines = ["| " + " | ".join(header) + " |", "|" + "|".join("---" for _ in header) + "|"]
    for row in rows:
        lines.append("| " + " | ".join(str(cell).replace("|", "\\|").replace("\n", " ") for cell in row) + " |")
    return "\n".join(lines)


def short(rel):
    return rel.replace("intellij-plugin/", "").replace("src/org/hyperskill/academy/", "…/")


def write_report(data, client, history, out):
    out.mkdir(parents=True, exist_ok=True)
    sources = Sources(ROOT)
    stats = Stats(data, sources)
    csv_rows = []
    md = []

    def table(name, header, rows, key_columns=1):
        md.append(md_table(header, rows))
        for row in rows:
            key = " / ".join(str(cell) for cell in row[:key_columns])
            for column, value in zip(header[key_columns:], row[key_columns:]):
                csv_rows.append((name, key, column, value))

    now = datetime.now().strftime("%Y-%m-%d %H:%M")
    sample = data["step_sample"]
    md.append("# What the Hyperskill server serves vs. what the plugin supports\n")
    md.append(f"Generated {now} by `scripts/dead-code/hyperskill_usage.py` from the public API of hyperskill.org, read "
              f"anonymously. The data: {client.cache_hits + client.requests} responses, cached in "
              f"`build/reports/dead-code/hyperskill-data/cache`; filling the cache took "
              + ("; ".join(f"{h['requests']} requests ({h['bytes'] / 1e6:.0f} MB, {h['seconds'] // 60} min) on "
                           f"{h['time'][:16].replace('T', ' ')}" for h in history) or "requests not recorded")
              + f"; this run made {client.requests}.")
    if not data["complete"] or client.missing:
        md.append(f"\n**Incomplete data**: the request budget ran out or {client.missing} responses are missing "
                  f"from the cache; the counts below are lower bounds.")
    if sample:
        md.append(f"\n**Steps are a sample**: {sample['ranges']} of {sample['of']} ranges of 100 step ids; "
                  f"step counts are not scaled.")
    md.append("""
**Measured** (from the server): every project, stage and step by id, including hidden and deprecated ones, and every
topic up to the largest one a step belongs to. "Live" means not deprecated (the step, and its project or topic).
"In the catalog" means listed by `/api/projects`. A step belongs to a project when it is the step of a stage, to a
topic when its `topic` is set, and to neither otherwise (old or unattached steps).

**Inferred** (by this script): language families (`python3`, `python` → Python), the language of a topic without
`programming_language` (the language group it is in, like "Programming languages > Kotlin", else the most common
language of its code steps), and which plugin code handles what. The plugin
side is read from the sources where it is data (HyperskillLanguages, HYPERSKILL_ENVIRONMENTS, QuizTask.BLOCK_NAMES,
the `<configurator>` registrations) and from the tables of the script otherwise. Line counts include every platform
branch (`branches/<version>`) and resources; "code lines" are the Kotlin and Java lines among them.

**Not visible**: what the planner offers to a given learner (it needs an account), and the courses learners already
have on disk: a deprecated project or a removed step can still be in a project a learner opened before.
""")

    md.append("## Overview\n")
    table("overview", ["Items", "Which", "Count"], stats.overview(), key_columns=2)

    # ---- languages ----
    md.append("\n## Languages\n")
    md.append("Server values: `project:` is a project's `language`, `topic:` a topic's `programming_language`, "
              "`code:` a key of a code step's `code_templates`. \"Accepted\" means HyperskillLanguages has the value "
              "as its request language, so a project or a problems course can be created with it.\n")
    language_rows, language_values = stats.languages()
    accepted_values = set(stats.request_languages)
    rows = []
    for family in sorted(language_rows, key=lambda f: -sum(language_rows[f].values())):
        counts = language_rows[family]
        plugin = FAMILIES.get(family)
        modules = plugin["modules"] if plugin else []
        size = sources.size(modules) if modules else None
        hs_configurators = sorted({c["class"] for c in stats.configurators
                                   if plugin and c["language"] == plugin["language_id"] and c["courseType"] == "Hyperskill"})
        accepted = sorted(v.split(":", 1)[1] for v in language_values[family]
                          if v.startswith("project:") and v.split(":", 1)[1] in accepted_values)
        rows.append([family, ", ".join(sorted(language_values[family]))[:160],
                     f"{counts['projects']} / {counts['projects live']} / {counts['projects listed']}",
                     counts["stages"], counts["topics"], f"{counts['topic steps']} / {counts['topic steps live']}",
                     f"{counts['code steps']} / {counts['code steps live']}",
                     ", ".join(accepted) or ("yes" if family in stats.accepted_families else "no"),
                     ", ".join(hs_configurators) or "-",
                     ", ".join(m.replace("intellij-plugin/", "") for m in modules) or "-",
                     f"{size['code_lines']} / {size['test_lines']}" if size else "-"])
    table("languages", ["Family", "Server values", "Projects all / live / catalog", "Stages", "Topics",
                        "Topic steps all / live", "Code steps all / live", "Accepted by the plugin",
                        "Hyperskill configurator", "Module", "Code / test lines"], rows)
    shared = [[m.replace("intellij-plugin/", ""), what, sources.size([m])["code_lines"]] for m, what in SHARED_MODULES.items()]
    md.append("\nShared modules: " + "; ".join(f"`{m}` ({what}, {lines} code lines)" for m, what, lines in shared) + ".")
    md.append("\nHyperskillLanguages entries: " + ", ".join(
        f"`{entry}` ({request})" for entry, _, _, request in stats.hs_languages) + ".")

    # ---- environments ----
    md.append("\n## Environments\n")
    md.append(f"HYPERSKILL_ENVIRONMENTS maps {', '.join(f'`{k}` → `{v}`' for k, v in stats.environments.items())}; "
              "an empty environment is the default one, any other value fails as \"Unsupported environment\". A "
              "Hyperskill course takes the configurator registered for its language, the `Hyperskill` course type "
              "and its environment, else the `PyCharm` one with the same environment.\n")
    language_ids = {request: language_id for request, language_id in stats.request_languages.items()}
    rows = []
    environment_counts = stats.project_environments()
    for (language, environment, state), count in sorted(environment_counts.items(), key=lambda kv: (-kv[1], kv[0])):
        raw_environment = "" if environment == "(empty)" else environment
        mapped = "" if raw_environment == "" else stats.environments.get(raw_environment)
        language_id = language_ids.get(language)
        if language_id is None:
            plugin = "language not accepted"
        elif mapped is None:
            plugin = "environment not mapped: fails"
        else:
            found = [c for c in stats.configurators if c["language"] == language_id and c["environment"] == mapped
                     and c["courseType"] == "Hyperskill"] or \
                    [c for c in stats.configurators if c["language"] == language_id and c["environment"] == mapped
                     and c["courseType"] == "PyCharm"]
            plugin = ", ".join(sorted({c["class"] + (f" ({c['os']})" if c["os"] else "") for c in found})) \
                or f"no configurator for `{mapped}`: fails"
        rows.append([language, environment, state, count, plugin])
    table("environments", ["Project language", "Environment", "State", "Projects", "Plugin configurator"], rows,
          key_columns=3)

    md.append("\nConfigurator registrations and the server projects that can reach them:\n")
    rows = []
    for c in sorted(stats.configurators, key=lambda c: (c["language"], c["courseType"], c["environment"])):
        requests = [r for r, language_id in stats.request_languages.items() if language_id == c["language"]]
        env_values = [k for k, v in stats.environments.items() if v == c["environment"]] if c["environment"] else [""]
        reachable = c["courseType"] in ("Hyperskill", "PyCharm") and requests and env_values
        hyperskill_exists = any(o["language"] == c["language"] and o["environment"] == c["environment"]
                                and o["courseType"] == "Hyperskill" for o in stats.configurators)
        if c["courseType"] == "PyCharm" and hyperskill_exists:
            how = "only wrapped by the Hyperskill one (or where that one is off: os, Android Studio)"
        elif not reachable:
            how = "unreachable for Hyperskill courses"
        else:
            how = "selected by the registration"
        projects = sum(1 for x in stats.projects.values() if x["language"] in requests
                       and x["environment"] in env_values and not x["deprecated"]) if reachable else 0
        rows.append([c["class"], c["language"], c["courseType"], c["environment"] or "(empty)", c["os"] or "-",
                     short(c["file"]), how, projects])
    table("configurators", ["Configurator", "Language id", "Course type", "Environment", "OS", "Registered in",
                            "Use", "Live projects"], rows)

    # ---- step types ----
    md.append("\n## Step types\n")
    md.append("The block name of each step and what HyperskillTaskBuilder makes of it: `pycharm` → EduTask or the "
              "task type of its options, `code` → CodeTask, `text` → TheoryTask, QuizTask.BLOCK_NAMES → QuizTask, "
              "anything else → UnsupportedTask. Counts are all / live.\n")
    rows = []
    for block, counts in sorted(stats.blocks().items(), key=lambda kv: -kv[1]["all"]):
        if block == "pycharm":
            task = "EduTask (see task types below)"
        elif block == "code":
            task = "CodeTask"
        elif block == "text":
            task = "TheoryTask"
        elif block in stats.quiz_blocks:
            task = "QuizTask"
        else:
            task = "**UnsupportedTask**"
        rows.append([block, f"{counts['topic']} / {counts['topic live']}", f"{counts['project']} / {counts['project live']}",
                     counts["other"], counts["ide_compatible"], task])
    table("blocks", ["Block", "Topic steps", "Project stage steps", "Other steps", "is_ide_compatible", "Plugin task"],
          rows)

    md.append("\nProject stages with a `pycharm` step, by the task type of its options and remote testing "
              "(`pluginTaskTypes` knows edu, ide, output, remote_edu and theory; anything else becomes EduTask):\n")
    rows = []
    for (task_type, remote), counts in sorted(stats.stage_task_types().items(), key=lambda kv: -kv[1]["all"]):
        languages = ", ".join(f"{k} {v}" for k, v in counts.most_common() if k not in ("all", "live"))
        plugin = "RemoteEduTask" if remote == "remote" else {
            "edu": "EduTask", "output": "OutputTask", "ide": "IdeTask", "theory": "TheoryTask",
            "remote_edu": "RemoteEduTask"}.get(task_type, "EduTask (fallback)")
        rows.append([task_type, remote, counts["all"], counts["live"], languages, plugin])
    table("stage-task-types", ["task_type", "Checking", "Stages", "Live", "By project language", "Plugin task"], rows,
          key_columns=2)

    for title, field, only in (("Step `framework` values", "framework", lambda x: True),
                               ("`check_profile` of project stage steps", "check_profile", lambda x: x["in_project"]),
                               ("`lesson_type` of `pycharm` stage steps", "lesson_type",
                                lambda x: x["in_project"] and x["block"] == "pycharm")):
        values = stats.field_values(field, only)
        md.append(f"\n{title}: " + ", ".join(f"`{k}` {v}" for k, v in values.most_common(20)) + ".")
        for key, value in values.items():
            csv_rows.append((field, key, "steps", value))

    md.append("\n## Code step languages\n")
    md.append("The keys of `code_templates`: the plugin takes the one with the highest version as the submission "
              "language. `HyperskillLanguages` names are the fallback when a task has none.\n")
    code_languages = collections.Counter()
    code_live = collections.Counter()
    for x in stats.steps.values():
        for language in x["code_languages"]:
            code_languages[language] += 1
            code_live[language] += x["live"]
    names = {name for _, _, name, _ in stats.hs_languages}
    rows = [[language, family_of(language), count, code_live[language],
             "yes" if family_of(language) in stats.accepted_families else "no",
             "yes" if language in names else "-"] for language, count in code_languages.most_common()]
    table("code-languages", ["Key", "Family", "Steps", "Live", "Family accepted", "Is a HyperskillLanguages name"], rows)

    md.append("\n## Project build files\n")
    md.append("File names in the additional files of the projects (directories cut), by language family: the most "
              "common ones.\n")
    rows = []
    for family, counter in sorted(stats.build_files().items(), key=lambda kv: -kv[1]["(projects)"]):
        common = ", ".join(f"{name} {count}" for name, count in counter.most_common(12) if name != "(projects)")
        rows.append([family, counter["(projects)"], common])
    table("build-files", ["Family", "Projects", "Files"], rows)

    # ---- the two lists ----
    all_candidates = candidates(stats)
    for c in all_candidates:
        c["size"] = sources.size(c["paths"])
        c["declarations"] = [d for d in (sources.declaration(suffix, name) for suffix, name in c["parts"]) if d]

    md.append("\n## Plugin support the server never uses\n")
    md.append("Code that no Hyperskill course can reach, or that runs only for data of which the server has no live "
              "item. Files go whole; declarations are parts of other files (measured by brace matching); "
              "\"also touches\" lists the other main sources naming what goes, which would need an edit. Lines: code "
              "(Kotlin, Java) / all main files (with resources) / tests, every platform branch included.\n")
    unused = [c for c in all_candidates if c["group"] == "unused"]
    rows = []
    for c in unused:
        size = c["size"]
        declared = sum(lines for _, _, lines in c["declarations"])
        rows.append([c["title"], c["server_text"], c["reach_text"], f"{size['main_files']} / {size['test_files']}",
                     f"{size['code_lines'] + declared} / {size['main_lines'] + declared} / {size['test_lines']}",
                     c["certainty"]])
    table("unused", ["What", "Server (all, live)", "Reachable", "Files main / test", "Lines code / main / test",
                     "Certainty"], rows)
    for certainty in ("high", "medium", "low"):
        chosen = [c for c in unused if c["certainty"] == certainty]
        total = [sum(c["size"][k] for c in chosen) for k in ("code_lines", "main_lines", "test_lines")]
        md.append(f"\n{certainty.capitalize()} certainty, together: {total[0]} code lines, {total[1]} main lines "
                  f"with resources, {total[2]} test lines, plus "
                  f"{sum(n for c in chosen for _, _, n in c['declarations'])} lines of declarations.")
    for c in unused:
        write_candidate(md, sources, c)

    thin = [c for c in all_candidates if c["group"] == "thin"]
    if thin:
        md.append("\n## Plugin support few server items use\n")
        md.append("Reachable and used, but by at most one project in the catalog and fewer than 100 live topic "
                  "steps: a product decision.\n")
        table("thin", ["What", "Server (all, live)", "Files main / test", "Lines code / main / test"],
              [[c["title"], c["server_text"], f"{c['size']['main_files']} / {c['size']['test_files']}",
                f"{c['size']['code_lines']} / {c['size']['main_lines']} / {c['size']['test_lines']}"] for c in thin])
        for c in thin:
            if c["note"]:
                md.append(f"\n{c['title']}: {c['note']}")

    md.append("\n## Checked and in use\n")
    table("used", ["What", "Server (all, live)"],
          [[c["title"], c["server_text"]] for c in all_candidates if c["group"] == "used"])

    md.append("\n## Server data the plugin doesn't handle\n")
    for gap in gaps(stats, environment_counts, code_languages, code_live):
        md.append(f"- {gap}")
    refused = refused_ide_projects(stats)
    if refused:
        md.append("\nLive projects with IDE stages that the plugin refuses:\n")
        table("refused-projects", ["Id", "Title", "Language", "Environment", "Catalog", "is_ide_required",
                                   "Stage steps", "check_profile"],
              [[x["id"], x.get("title", ""), x["language"] or "(empty)", x["environment"] or "(empty)",
                "yes" if x["listed"] else "no", "yes" if x.get("is_ide_required") else "no",
                " ".join(f"{k}={v}" for k, v in sorted(x["stage_blocks"].items())),
                " ".join(sorted(x["check_profiles"])) or "-"] for x in refused])

    if sources.missing:
        md.append("\n## Paths of the script's tables that don't exist\n")
        md.append(", ".join(f"`{m}`" for m in sorted(set(sources.missing))))

    (out / "hyperskill-usage.md").write_text("\n".join(md) + "\n", encoding="utf-8", newline="\n")
    with open(out / "hyperskill-usage.csv", "w", encoding="utf-8", newline="") as file:
        writer = csv.writer(file, lineterminator="\n")
        writer.writerow(["table", "key", "column", "value"])
        writer.writerows(csv_rows)
    with open(out / "hyperskill-projects.csv", "w", encoding="utf-8", newline="") as file:
        writer = csv.writer(file, lineterminator="\n")
        writer.writerow(["id", "title", "language", "environment", "deprecated", "in_catalog", "readiness",
                         "use_ide", "is_ide_required", "is_template_based", "is_beta", "stages", "plugin_accepts",
                         "stage_steps"])
        for x in sorted(stats.projects.values(), key=lambda x: x["id"]):
            writer.writerow([x["id"], x.get("title", ""), x["language"], x["environment"], x["deprecated"],
                             x["listed"], x.get("readiness"), x.get("use_ide"), x.get("is_ide_required"),
                             x.get("is_template_based"), x.get("is_beta"), len(x.get("stages_ids") or []),
                             x["ide_language"], " ".join(f"{k}={v}" for k, v in sorted(x["stage_blocks"].items()))])
    log(f"wrote {out / 'hyperskill-usage.md'}, hyperskill-usage.csv and hyperskill-projects.csv")


def write_candidate(md, sources, c):
    size = c["size"]
    md.append(f"\n### {c['title']}\n")
    if c["note"]:
        md.append(c["note"] + "\n")
    if size["main"] or size["test"]:
        md.append("Files: " + ", ".join(f"`{short(f)}` ({sources.lines(f)})" for f in size["main"] + size["test"]))
    if c["declarations"]:
        md.append("\nDeclarations: " + ", ".join(f"`{short(f)}:{line}` ({count} lines)"
                                                for f, line, count in c["declarations"]))
    if c["refs"]:
        touched = sources.referring(c["refs"], exclude=size["main"])
        if touched:
            md.append("\nAlso touches: " + ", ".join(f"`{short(f)}`" for f in touched[:25])
                      + (f" and {len(touched) - 25} more" if len(touched) > 25 else ""))
    if c["key"] == "stepik-registrations":
        lines = [f"`{short(f)}:{i + 1}`" for f, text in sorted(sources.files.items())
                 if f.endswith(".xml") and not sources.is_test(f) for i, line in enumerate(text.splitlines())
                 if 'courseType="Stepik"' in line or 'environment="Gradle"' in line]
        md.append("Lines: " + ", ".join(lines))


def refused_ide_projects(stats):
    """Live projects with `pycharm` or `code` stages in a language HyperskillLanguages doesn't accept."""
    return sorted((x for x in stats.projects.values() if not x["deprecated"] and not x["ide_language"]
                   and (x["stage_blocks"].get("pycharm:edu") or x["stage_blocks"].get("code"))),
                  key=lambda x: (not x["listed"], x["id"]))


def gaps(stats, environment_counts, code_languages, code_live):
    """What the server serves that the plugin can't open or treats as unknown, most relevant first."""
    result = []
    live_projects = [x for x in stats.projects.values() if not x["deprecated"]]

    refused = [x for x in live_projects if not x["ide_language"]]
    ide_like = refused_ide_projects(stats)
    if ide_like:
        result.append(
            f"**Live projects with IDE stages (`pycharm` or `code`) in a language the plugin refuses**: "
            f"{len(ide_like)}, {sum(1 for x in ide_like if x['listed'])} in the catalog, "
            f"{sum(1 for x in ide_like if x.get('is_ide_required'))} with is_ide_required; see the table below. "
            f"HyperskillLanguages has no entry for their language, so opening one fails with \"unsupported "
            f"language\". Most are Python-tested (`hyperskill_python`) projects whose files are `.sql` or `.sh`.")
    other = collections.Counter(x["language"] or "(empty)" for x in refused if x not in ide_like)
    if other:
        result.append("Live projects in languages the plugin refuses whose stages are all website steps (`string`, "
                      "`prompt`, `sql`, `choice`...), so probably never opened in the IDE: " + ", ".join(
                          f"`{language}` {count}" for language, count in other.most_common()) + ".")

    for (language, environment, state), count in sorted(environment_counts.items(), key=lambda kv: -kv[1]):
        if state != "live" or language not in stats.request_languages or environment == "(empty)":
            continue
        mapped = stats.environments.get(environment)
        language_id = stats.request_languages[language]
        listed = sum(1 for x in live_projects if x["language"] == language and x["environment"] == environment
                     and x["listed"])
        if mapped is None:
            result.append(f"`{language}` projects with environment `{environment}`: {count} live, {listed} in the "
                          f"catalog. HYPERSKILL_ENVIRONMENTS doesn't map it: \"Unsupported environment\".")
        elif not any(c["language"] == language_id and c["environment"] == mapped for c in stats.configurators):
            result.append(f"`{language}` projects with environment `{environment}`: {count} live, {listed} in the "
                          f"catalog. It maps to `{mapped}`, but no configurator is registered for it, so the course "
                          f"can't be created (outside Android Studio it is refused even before).")
    android_steps = [x for x in stats.steps.values() if x["framework"].lower() == "android"]
    if android_steps:
        kinds = collections.Counter(x["kind"] + (" live" if x["live"] else "") for x in android_steps)
        result.append(f"Steps with `framework: Android`: {len(android_steps)} (" + ", ".join(
            f"{k} {v}" for k, v in kinds.most_common()) + "). They need an Android problems course, which no "
                                                         "configurator can create.")

    topic_steps = collections.Counter()
    topic_live = collections.Counter()
    for x in stats.steps.values():
        if x["kind"] == "topic":
            family = stats.topic_family.get(x["topic"], "(none)")
            topic_steps[family] += 1
            topic_live[family] += x["live"]
    missing = [f for f in topic_steps if f not in stats.accepted_families and f != "(none)" and topic_live[f]]
    if missing:
        result.append("Live topic steps in languages without a HyperskillLanguages entry (inferred topic language): "
                      + ", ".join(f"{f} {topic_live[f]} (of {topic_steps[f]})"
                                  for f in sorted(missing, key=lambda f: -topic_live[f]))
                      + ". If the website asks the IDE to open one with that language, the plugin refuses it as "
                        "\"unsupported language\"; with the learner's track language it opens there. Which one the "
                        "website sends is not visible anonymously.")
    unaccepted_code = [(language, count) for language, count in code_languages.most_common()
                       if family_of(language) not in stats.accepted_families]
    if unaccepted_code:
        result.append("Code step templates in languages without a HyperskillLanguages entry: " + ", ".join(
            f"`{language}` {count} ({code_live[language]} live)" for language, count in unaccepted_code)
                      + ". The ones with no live step belong to old steps with templates in many languages.")

    for block, counts in sorted(stats.blocks().items(), key=lambda kv: -kv[1]["all"]):
        if block not in stats.supported_blocks:
            result.append(f"`{block}` steps: {counts['all']} ({counts['topic live'] + counts['project live']} live; "
                          f"{counts['topic']} in topics, {counts['project']} in project stages, {counts['other']} in "
                          f"neither). They open as UnsupportedTask with a link to the website.")
    for (task_type, remote), counts in stats.stage_task_types().items():
        if task_type not in ("edu", "output", "ide", "theory", "remote_edu"):
            result.append(f"`pycharm` stages with task_type `{task_type}`: {counts['all']} ({counts['live']} live), "
                          f"built as EduTask.")

    by_family = collections.defaultdict(set)
    for language in code_languages:
        by_family[family_of(language)].add(language)
    stale = [(entry, name, request, sorted(by_family[family_of(request)] or by_family[family_of(name)]))
             for entry, _, name, request in stats.hs_languages
             if name not in code_languages and (by_family[family_of(request)] or by_family[family_of(name)])]
    if stale:
        result.append("HyperskillLanguages names that no code step uses as a template key: " + ", ".join(
            f"`{entry}` sends `{name}` (the server has {', '.join(f'`{k}`' for k in keys)})"
            for entry, name, request, keys in stale)
                      + ". HyperskillSubmitConnector falls back to this name when a CodeTask has no submission "
                        "language (courses from before it was stored), so such a submission names a language the "
                        "step doesn't have.")
    return result


# ====================================================================================================================
# Entry point
# ====================================================================================================================

def parse_args():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--offline", action="store_true", help="use the cache only, never the network")
    parser.add_argument("--fetch-only", action="store_true", help="fill the cache, write no report")
    parser.add_argument("--rate", type=float, default=2.0, help="requests per second at most (default 2)")
    parser.add_argument("--max-requests", type=int, default=3000, help="network requests at most (default 3000)")
    parser.add_argument("--step-batches", type=int, default=0,
                        help="sample this many random ranges of 100 step ids instead of fetching all of them")
    parser.add_argument("--seed", type=int, default=1, help="random seed of --step-batches")
    parser.add_argument("--no-additional-files", action="store_true", help="skip the build files of each project")
    parser.add_argument("--cache", default=str(CACHE), help="cache directory")
    parser.add_argument("--out", default=str(OUT), help="report directory")
    return parser.parse_args()


def main():
    args = parse_args()
    client = Client(args.cache, args.rate, args.max_requests, args.offline)
    started = time.monotonic()
    data = fetch_all(client, args)
    seconds = time.monotonic() - started
    log(f"fetched: {client.requests} network requests ({client.downloaded / 1e6:.1f} MB), {client.cache_hits} from "
        f"the cache, {client.missing} missing offline, {seconds:.0f} s")
    history = fetch_history(args.cache)
    if client.requests:
        history.append({"time": datetime.now().isoformat(timespec="seconds"), "requests": client.requests,
                        "bytes": client.downloaded, "seconds": round(seconds)})
        (Path(args.cache) / "fetch-log.json").write_text(json.dumps(history, indent=1) + "\n", encoding="utf-8")
    if not args.fetch_only:
        write_report(data, client, history, Path(args.out))
    return 0


def fetch_history(cache):
    """The runs that filled the cache: [{time, requests, bytes, seconds}]."""
    path = Path(cache) / "fetch-log.json"
    return json.loads(path.read_text(encoding="utf-8")) if path.exists() else []


if __name__ == "__main__":
    sys.exit(main())
