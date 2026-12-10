#!/usr/bin/env python3
"""Find unused, undeclared and misdeclared Gradle dependencies with the Dependency Analysis Gradle Plugin.

Usage:
  python3 scripts/dead-code/dependency_analysis.py                 # environmentName of gradle.properties
  python3 scripts/dead-code/dependency_analysis.py --env 262       # another environment
  python3 scripts/dead-code/dependency_analysis.py --steps report  # rebuild the summary from the saved results
  python3 scripts/dead-code/dependency_analysis.py --keep-worktree # keep the worktree and its build for a rerun

Takes about 12 minutes (a full compilation of main and test sources, and the analysis of every jar on the
classpaths, the IDEs' included). Needs Python 3.8+. Output:
  build/reports/dead-code/dependency-analysis.md   summary grouped by module, with the noise of this build separated
  build/reports/dead-code/dependency-analysis/     the plugin's own reports: projects/root/build-health-report.*,
                                                   per project final-advice.json and dependency-trace-report.json,
                                                   logs/build-health.log

How it works: the plugin (https://github.com/autonomousapps/dependency-analysis-gradle-plugin, `buildHealth`) must
be loaded in the classloader of the Kotlin Gradle Plugin, which here comes from buildSrc. So it can't be applied in
settings.gradle.kts as its README suggests; instead the script, in a temporary git worktree of HEAD, adds the plugin
to the buildSrc dependencies and applies `com.autonomousapps.dependency-analysis` in `common-conventions`, which every
project (the root included) applies. The checkout itself is not touched and uncommitted changes are not analyzed.

The IDEs come from the checkout's `.intellijPlatform/ides` (or the main worktree's): the script stops if an IDE of
the environment is missing there, unless --allow-ide-download. Gradle runs with --no-daemon (a single-use daemon
with its own heap, --heap), so it doesn't touch the daemons of other builds. Standard library only.
"""
import argparse
import json
import os
import re
import shutil
import stat
import subprocess
import time
from datetime import datetime
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
ROOT = SCRIPT_DIR.parent.parent
GRADLEW = "gradlew.bat" if os.name == "nt" else "gradlew"
IDES_CACHE_PROPERTY = "org.jetbrains.intellij.platform.intellijPlatformIdesCache"
DAGP_ARTIFACT = "com.autonomousapps:dependency-analysis-gradle-plugin"
DAGP_VERSION = "3.21.0"
DAGP_ID = "com.autonomousapps.dependency-analysis"
WORKTREE_NAME = "dep-analysis"
STEPS = ("analyze", "report")
# IDE versions of gradle-<env>.properties the build resolves: baseIDE (idea), hs-Cpp (clion), hs-CSharp (rider)
IDE_PROPERTIES = ("ideaVersion", "clionVersion", "riderVersion")


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--env", help="environmentName to analyze (default: gradle.properties)")
    parser.add_argument("--steps", default=",".join(STEPS), help="comma-separated: " + ",".join(STEPS))
    parser.add_argument("--out", default=str(ROOT / "build" / "reports" / "dead-code"), help="report directory")
    parser.add_argument("--work-dir", help="where the worktree goes (default: .claude/worktrees of the main worktree)")
    parser.add_argument("--version", default=DAGP_VERSION, help=f"plugin version (default {DAGP_VERSION})")
    parser.add_argument("--ides-cache", help="IntelliJ Platform IDEs cache (default: .intellijPlatform/ides)")
    parser.add_argument("--allow-ide-download", action="store_true", help="run even if an IDE isn't in the cache")
    parser.add_argument("--heap", default="6g", help="-Xmx of the Gradle daemon")
    parser.add_argument("--keep-worktree", action="store_true", help="keep it (and its build) for a faster rerun")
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


def git(*args, cwd=ROOT, check=True):
    # test data has long file names: in a nested worktree they pass 260 characters on Windows
    cmd = ["git", "-c", "core.longpaths=true", *args]
    return subprocess.run(cmd, cwd=cwd, check=check, capture_output=True, text=True).stdout.strip()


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
    """A worktree of the commit with tracked files as committed: a kept worktree loses the previous patch."""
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


def main_worktree():
    common = Path(git("rev-parse", "--path-format=absolute", "--git-common-dir"))
    return common.parent if common.name == ".git" else ROOT


def find_ides_cache(args):
    if args.ides_cache:
        return Path(args.ides_cache)
    for root in (ROOT, main_worktree()):
        cache = root / ".intellijPlatform" / "ides"
        if cache.is_dir():
            return cache
    return None


def check_ides(env, cache, allow_download):
    """The IDEs the build resolves must already be extracted in the cache: downloading them takes long."""
    versions = read_properties(ROOT / f"gradle-{env}.properties")
    missing = [versions[p] for p in IDE_PROPERTIES if p in versions and not (cache and (cache / versions[p]).is_dir())]
    if not missing:
        return
    message = f"not in the IDE cache {cache}: {', '.join(missing)}"
    if not allow_download:
        raise SystemExit(message + ". Build them once in the checkout, pass --ides-cache, or --allow-ide-download.")
    log(message + ": the build downloads them")


# ---------- the patch ----------

def insert_after(path, pattern, text):
    content = path.read_text(encoding="utf-8")
    match = re.search(pattern, content, re.M)
    if not match:
        raise SystemExit(f"can't patch {path}: no line matches {pattern!r}. Update {Path(__file__).name}.")
    path.write_text(content[:match.end()] + "\n" + text + content[match.end():], encoding="utf-8")


def patch(worktree, version, env, cache, heap):
    """Load the plugin in the buildSrc classloader, next to the Kotlin Gradle Plugin, and apply it everywhere."""
    insert_after(worktree / "buildSrc" / "build.gradle.kts", r"^dependencies \{$",
                 f'  implementation("{DAGP_ARTIFACT}:{version}")')
    insert_after(worktree / "buildSrc" / "src" / "main" / "kotlin" / "common-conventions.gradle.kts", r"^plugins \{$",
                 f'  id("{DAGP_ID}")')
    properties = [f"environmentName={env}", f"org.gradle.jvmargs=-Xmx{heap} -XX:MaxMetaspaceSize=2g"]
    if cache:
        properties.append(f"{IDES_CACHE_PROPERTY}={cache.as_posix()}")
    with open(worktree / "gradle.properties", "a", encoding="utf-8") as fh:
        fh.write("\n# dependency analysis, local only\n" + "\n".join(properties) + "\n")


# ---------- steps ----------

def project_dirs(worktree):
    """Gradle project path -> directory, from settings.gradle.kts."""
    settings = (worktree / "settings.gradle.kts").read_text(encoding="utf-8")
    block = re.search(r"include\((.*?)\)", settings, re.S).group(1)
    projects = {":": worktree}
    for name in re.findall(r'"([^"]+)"', block):
        projects[":" + name] = worktree.joinpath(*name.split(":"))
    return projects


def step_analyze(args, env, sha, out, logs):
    cache = find_ides_cache(args)
    check_ides(env, cache, args.allow_ide_download)
    work_dir = Path(args.work_dir) if args.work_dir else main_worktree() / ".claude" / "worktrees"
    reused = (work_dir / WORKTREE_NAME / ".git").exists()
    worktree = ensure_worktree(work_dir / WORKTREE_NAME, sha)
    patch(worktree, args.version, env, cache, args.heap)
    gradle = [worktree / GRADLEW, "--no-daemon", "--console=plain", "--continue"]
    code = run([*gradle, "buildHealth"], worktree, logs / "build-health.log")
    raw = out / "dependency-analysis"
    remove_tree(raw / "projects")
    copied = 0
    for path, directory in project_dirs(worktree).items():
        reports = directory / "build" / "reports" / "dependency-analysis"
        if reports.is_dir():
            target = raw / "projects" / (path.strip(":").replace(":", "_") or "root")
            # without the inputs of the analysis, the classes of every IDE jar: gigabytes
            skip = shutil.ignore_patterns("intermediates", "dependencies", "unfiltered-advice.json")
            shutil.copytree(reports, target, ignore=skip)
            copied += 1
    log(f"copied the reports of {copied} projects to {raw}")
    if code != 0 and not (raw / "projects" / "root" / "build-health-report.json").exists():
        raise SystemExit(f"buildHealth failed, see {logs / 'build-health.log'}")
    if not args.keep_worktree:
        try:
            remove_worktree(worktree)
        except OSError as e:  # a file the Kotlin daemon still holds
            log(f"couldn't remove the worktree, delete {worktree} and run `git worktree prune`: {e}")
    return {"env": env, "commit": sha, "plugin": args.version, "exit_code": code,
            "date": datetime.now().isoformat(timespec="minutes"), "reused_worktree": reused}


# ---------- report ----------
#
# The plugin's advice, sorted into what is worth acting on and what this build makes it misread. Categories:
#   real        ordinary libraries and dependencies between the build's modules
#   convention  test dependencies the convention plugins declare in every module
#   testOutput  `testImplementation(project(X, "testOutput"))`: test class directories the plugin can't see into
#   packaging   `:intellij-plugin`'s dependencies on the modules it packages, it has no code of its own
#   platform    IntelliJ Platform artifacts, and libraries only the IDE loads by reflection
#   kmp         a library declared by its Kotlin Multiplatform name and used through its `-jvm` artifact

CONFIGURATION_SUFFIXES = ("CompileOnlyApi", "Implementation", "CompileOnly", "RuntimeOnly", "Api",
                          "AnnotationProcessor")
PLATFORM_PREFIXES = ("bundledPlugin:", "bundledModule:", "localIde:", "localPlugin:", "com.jetbrains.intellij.",
                     "com.jetbrains.plugins:", "com.jetbrains:jbr")
KIND_ORDER = {"remove": 0, "change": 1, "add": 2}
EMPTY_TEST_OUTPUT = "that module has no test sources, so its `testOutput` is empty"
NOISE = {
    "testOutput": "`testImplementation(project(X, \"testOutput\"))` adds X's compiled test classes as plain directories, "
                  "which the plugin doesn't attribute to X: it reports the declaration as unused even where the tests "
                  "extend X's test base classes. Listed only where X has test sources; where it has none, the "
                  "declaration really is empty and is listed with the findings.",
    "packaging": "`:intellij-plugin` has no main sources: it packages hs-core into the plugin jar and the content modules "
                 "it declares with `pluginModule(...)`, so none of them is used by its code.",
    "platform": "The IDE, its bundled plugins and modules, Marketplace plugins and the IntelliJ test frameworks "
                "(IDE Starter, Driver) are provided by the IDE or by `intellijPlatform { ... }`, and some libraries are "
                "only loaded by the IDE's own code through reflection; advice about them says nothing about this plugin.",
    "kmp": "The library is declared by its Kotlin Multiplatform name and used through its `-jvm` artifact, at the version "
           "conflict resolution picked: the plugin asks to swap one for the other, which changes nothing.",
}


def advice_kind(advice):
    if not advice.get("toConfiguration"):
        return "remove"
    return "add" if not advice.get("fromConfiguration") else "change"


def source_set(configuration):
    """`testImplementation` -> test, `implementation` -> main."""
    for suffix in CONFIGURATION_SUFFIXES:
        if configuration.endswith(suffix) and len(configuration) > len(suffix):
            return configuration[:-len(suffix)]
    return "main"


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8")) if path.exists() else None


def project_report_dir(raw, project):
    return raw / "projects" / (project.strip(":").replace(":", "_") or "root")


def accessor(alias):
    return "libs." + re.sub(r"[-_]", ".", alias)


def catalog_libraries(root):
    """`group:name` -> `libs.foo.bar` of gradle/libs.versions.toml, and all library aliases."""
    text = (root / "gradle" / "libs.versions.toml").read_text(encoding="utf-8")
    section = re.search(r"^\[libraries\][ \t]*$(.*?)(?=^\[|\Z)", text, re.M | re.S).group(1)
    by_coordinates, aliases = {}, []
    for alias, body in re.findall(r"^([\w.-]+)\s*=\s*\{(.*)\}", section, re.M):
        module = re.search(r'module\s*=\s*"([^"]+)"', body)
        group, name = re.search(r'group\s*=\s*"([^"]+)"', body), re.search(r'\bname\s*=\s*"([^"]+)"', body)
        aliases.append(alias)
        if module or (group and name):
            by_coordinates[module.group(1) if module else f"{group.group(1)}:{name.group(1)}"] = accessor(alias)
    return by_coordinates, aliases


def unused_catalog_entries(root, aliases):
    """Catalog libraries no build script refers to, as `libs.foo.bar` or `findLibrary("foo-bar")`."""
    files = [p for p in root.rglob("*.gradle.kts")
             if not ({"build", ".gradle", ".claude"} & set(p.relative_to(root).parts))]
    files += list((root / "buildSrc" / "src").rglob("*.kt"))
    scripts = "\n".join(p.read_text(encoding="utf-8") for p in files)
    return [alias for alias in aliases
            if not re.search(re.escape(accessor(alias)) + r"\b", scripts)
            and not re.search(r'findLibrary\("' + re.escape(alias).replace(r"\-", "[-.]") + r'"\)', scripts)]


def convention_libraries(root, catalog):
    """Coordinates the convention plugins of buildSrc declare in every project that applies them -> plugin."""
    by_accessor = {known: coordinates for coordinates, known in catalog.items()}
    result = {}
    for script in (root / "buildSrc" / "src" / "main" / "kotlin").glob("*.gradle.kts"):
        for alias in re.findall(r'findLibrary\("([^"]+)"\)', script.read_text(encoding="utf-8")):
            if accessor(alias) in by_accessor:
                result[by_accessor[accessor(alias)]] = script.name[:-len(".gradle.kts")]
    return result


def has_test_sources(directory, env):
    return any(p.suffix in (".kt", ".java")
               for d in (directory / "testSrc", directory / "branches" / env / "testSrc") if d.is_dir()
               for p in d.rglob("*"))


def test_output_dependencies(project, script):
    """Projects whose `testOutput` the build script declares: `project("hs-core", "testOutput")`, path resolved."""
    result = set()
    for path in re.findall(r'project\("([^"]+)",\s*"testOutput"\)', script):
        result.add(path if path.startswith(":") else f"{project.rstrip(':')}:{path}")
    return result


def trace_key(coordinates, root_name):
    """The trace reports name a project `:a:b` as the module `<root>.a:b`."""
    identifier = coordinates["identifier"]
    if coordinates.get("type") == "project":
        *parents, name = identifier.strip(":").split(":")
        return ".".join([root_name, *parents]) + ":" + name
    return identifier


def trace_reasons(project_dir):
    """(source set, identifier) -> the plugin's reasons, from <source set>/dependency-trace-report.json."""
    result = {}
    for report in project_dir.glob("*/dependency-trace-report.json"):
        for entry in read_json(report) or []:
            name = entry.get("sourceKind", {}).get("name", report.parent.name)
            for dependency in entry.get("dependencies", []):
                result[(name, dependency["coordinates"]["identifier"])] = dependency.get("reasons", [])
    return result


def find_reasons(reasons, name, key):
    # a Kotlin Multiplatform library is used through its `-jvm` artifact, the other one only has the metadata
    candidates = [reasons.get((name, key)) or [], reasons.get((name, key + "-jvm")) or []]
    return next((c for c in candidates if any(r.get("type") not in ("unused", "undeclared") for r in c)), candidates[0])


def evidence(reasons):
    """The plugin's reasons, shortened: `imports 3 classes: a.B, ...`."""
    parts = []
    for reason in reasons:
        text = reason.get("reason", "")
        if reason.get("type") in ("undeclared", "unused") or not text:
            continue
        text = re.sub(r"(\d+) (\w+), \d+ of which are shown:", r"\1 \2, e.g.", text).rstrip(", ")
        parts.append(text[0].lower() + text[1:] if len(text) < 150 else text[0].lower() + text[1:147] + "...")
    return "; ".join(parts[:2]) or "no class of it is used"


def only_platform_reflection(reasons):
    used = [r for r in reasons if r.get("type") not in ("undeclared", "unused")]
    return bool(used) and all(r.get("type") == "reflection" and any(p in r.get("reason", "") for p in PLATFORM_PREFIXES)
                              for r in used)


def duplicates_by_dependency(item):
    """identifier -> the other dependencies that have some of its classes, from the duplicate-class warnings."""
    result = {}
    for duplicate in item.get("warning", {}).get("duplicateClasses", []):
        identifiers = [d["identifier"] for d in duplicate.get("dependencies", [])]
        for identifier in identifiers:
            result.setdefault(identifier, set()).update(i for i in identifiers if i != identifier)
    return result


class Context:
    def __init__(self, raw, env, advice):
        self.raw, self.env = raw, env
        self.catalog, self.aliases = catalog_libraries(ROOT)
        self.conventions = convention_libraries(ROOT, self.catalog)
        self.dirs = project_dirs(ROOT)
        self.root_name = re.search(r'rootProject\.name\s*=\s*"([^"]+)"',
                                   (ROOT / "settings.gradle.kts").read_text(encoding="utf-8")).group(1)
        self.scripts = {path: (d / "build.gradle.kts").read_text(encoding="utf-8")
                        for path, d in self.dirs.items() if (d / "build.gradle.kts").exists()}
        self.declared, self.dependents = {}, {}
        for project in advice:
            declarations = read_json(project_report_dir(raw, project) / "declarations.json") or []
            self.declared[project] = {d["identifier"] for d in declarations}
            for d in declarations:
                if d["identifier"].startswith(":") and source_set(d["configurationName"]) == "main" \
                        and project != ":intellij-plugin":
                    self.dependents.setdefault(d["identifier"], set()).add(project)

    def describe(self, identifier):
        alias = self.catalog.get(identifier)
        return f"`{identifier}` ({alias})" if alias else f"`{identifier}`"


def classify(project, entry, why_reasons, context, kmp_pairs):
    """(category, note) of one piece of advice."""
    coordinates, kind = entry["coordinates"], advice_kind(entry)
    identifier = coordinates["identifier"]
    source = entry.get("fromConfiguration")
    if coordinates.get("type") == "project":
        if project == ":intellij-plugin" and source_set(source or entry["toConfiguration"]) == "main":
            return "packaging", ""
        if source and source_set(source) == "test" \
                and identifier in test_output_dependencies(project, context.scripts.get(project, "")):
            if kind == "change" and source_set(entry["toConfiguration"]) == "main":
                return "real", "declared only as its `testOutput`, but main sources use it: really an add"
            if has_test_sources(context.dirs[identifier], context.env):
                return "testOutput", ""
            if kind == "remove":
                return "real", EMPTY_TEST_OUTPUT
        return "real", ""
    if identifier.startswith(PLATFORM_PREFIXES):
        return "platform", ""
    if (project, identifier) in kmp_pairs:
        return "kmp", ""
    convention = context.conventions.get(identifier)
    if convention and kind != "add" and not re.search(re.escape(context.catalog.get(identifier, "?")) + r"\b",
                                                       context.scripts.get(project, "")):
        return "convention", ""
    if only_platform_reflection(why_reasons):
        return "platform", "only the IDE loads it, by reflection"
    return "real", ""


def kmp_mismatches(item):
    """(project, identifier) of `remove foo` + `add foo-jvm` pairs."""
    advice = item.get("dependencyAdvice", [])
    removed = {a["coordinates"]["identifier"] for a in advice if advice_kind(a) == "remove"}
    pairs = set()
    for a in advice:
        identifier = a["coordinates"]["identifier"]
        if advice_kind(a) == "add" and identifier.endswith("-jvm") and identifier[:-4] in removed:
            pairs.update({(item["projectPath"], identifier), (item["projectPath"], identifier[:-4])})
    return pairs


def load_advice(raw):
    """ProjectAdvice of every project: build-health-report.json, or the projects' own final-advice.json."""
    health = read_json(raw / "projects" / "root" / "build-health-report.json")
    if health:
        return health, {a["projectPath"]: a for a in health["projectAdvice"]}
    advice = {}
    for path in (raw / "projects").glob("*/final-advice.json"):
        item = read_json(path)
        advice[item["projectPath"]] = item
    return None, advice


def collect_rows(advice, context):
    rows = []  # dicts: category, project, kind, entry, evidence, note
    for project in sorted(advice, key=lambda p: (p != ":", p)):
        item = advice[project]
        reasons = trace_reasons(project_report_dir(context.raw, project))
        duplicates = duplicates_by_dependency(item)
        kmp_pairs = kmp_mismatches(item)
        for entry in item.get("dependencyAdvice", []):
            configuration = entry.get("toConfiguration") or entry.get("fromConfiguration")
            why = find_reasons(reasons, source_set(configuration), trace_key(entry["coordinates"], context.root_name))
            category, note = classify(project, entry, why, context, kmp_pairs)
            kind, identifier = advice_kind(entry), entry["coordinates"]["identifier"]
            notes = [note] if note else []
            if kind == "add":
                shared = sorted(duplicates.get(identifier, set()) & context.declared.get(project, set()))
                if shared:
                    notes.append(f"its classes are also in the declared {', '.join(shared)}: classpath order decides")
            if entry.get("toConfiguration") == "api" and project not in context.dependents:
                notes.append("no module compiles against this one, so `api` changes nothing")
            # the reasons of an empty `testOutput` are about the module's main classes the tests use
            text = "declared as `project(..., \"testOutput\")`" if note == EMPTY_TEST_OUTPUT else evidence(why)
            rows.append({"category": category, "project": project, "kind": kind, "entry": entry,
                         "evidence": text, "note": "; ".join(notes)})
    return rows


def step_report(out, meta):
    raw = out / "dependency-analysis"
    health, advice = load_advice(raw)
    if not advice:
        raise SystemExit(f"no results in {raw}: run the analyze step first")
    context = Context(raw, str(meta.get("env") or read_properties(ROOT / "gradle.properties")["environmentName"]),
                      advice)
    rows = collect_rows(advice, context)
    plugin_rows = [(project, p["redundantPlugin"], p["reason"])
                   for project, item in sorted(advice.items()) for p in item.get("pluginAdvice", [])]
    lines = report_header(meta, health, rows, plugin_rows)
    lines += report_real(rows, context)
    lines += report_plugins(plugin_rows, context)
    lines += report_duplicates(advice)
    lines += report_conventions(rows, context)
    lines += report_catalog(unused_catalog_entries(ROOT, context.aliases))
    lines += report_noise(rows, context)
    target = out / "dependency-analysis.md"
    target.write_text("\n".join(lines) + "\n", encoding="utf-8")
    log(f"report: {target}")


def configuration_change(entry):
    return f"`{entry.get('fromConfiguration') or '-'}` -> `{entry.get('toConfiguration') or '-'}`"


def module_order(project):
    return project != ":", project


def report_header(meta, health, rows, plugin_rows):
    counts = {}
    for row in rows:
        key = row["kind"] if row["category"] == "real" else row["category"]
        counts.setdefault(row["project"], {}).setdefault(key, 0)
        counts[row["project"]][key] += 1
    for project, _, _ in plugin_rows:
        counts.setdefault(project, {}).setdefault("plugin", 0)
        counts[project]["plugin"] += 1
    lines = [
        "# Gradle dependencies: unused, undeclared, misdeclared",
        "",
        f"Environment {meta.get('env', '?')}, commit {str(meta.get('commit', '?'))[:9]}, "
        f"[Dependency Analysis Gradle Plugin](https://github.com/autonomousapps/dependency-analysis-gradle-plugin) "
        f"{meta.get('plugin', '?')} (`buildHealth`), run {meta.get('date', '?')} in {meta.get('minutes', '?')} min"
        f"{' (on a kept worktree with its build up to date)' if meta.get('reused_worktree') else ''}. "
        "Made by `scripts/dead-code/dependency_analysis.py`; the plugin's own reports are in `dependency-analysis/` "
        "(`projects/root/build-health-report.txt` is its full console report).",
        "",
        "The plugin compares the dependencies each source set declares with the classes its bytecode uses. "
        "Its advice is a list of candidates, not a verdict: a library can be needed only at runtime (reflection, "
        "service loaders, classes the IDE loads by name from `plugin.xml`), which bytecode analysis doesn't see.",
        "",
        "- **remove**: declared, but no class of it is used by that source set;",
        "- **add**: used directly, but it only comes transitively through another dependency;",
        "- **change**: declared on the wrong configuration: `api` (types in the module's public signatures) vs "
        "`implementation`, `runtimeOnly` (nothing used at compile time), or a main dependency only tests use.",
        "",
        "Advice the build makes the plugin misread is counted separately and listed at the end. The plugin gives no "
        "advice on what `intellijPlatform { ... }` declares (the IDE, bundled plugins and modules, Marketplace "
        "plugins): those are declared on the IntelliJ Platform Gradle Plugin's own configurations, which it doesn't "
        "read as declarations, and its usage data for them is unreliable (the classes of a plugin are in its content "
        "module jars, so a plugin the module plainly uses shows as unused). So unused platform declarations can't be "
        "found this way.",
        "",
        "| Module | remove | change | add | redundant plugins | convention test deps | noise |",
        "|--------|-------:|-------:|----:|------------------:|---------------------:|------:|",
    ]
    for project in sorted(counts, key=module_order):
        c = counts[project]
        noise = sum(c.get(k, 0) for k in NOISE)
        lines.append(f"| `{project}` | {c.get('remove', 0)} | {c.get('change', 0)} | {c.get('add', 0)} | "
                     f"{c.get('plugin', 0)} | {c.get('convention', 0)} | {noise} |")
    if health:
        lines += ["", f"The plugin's own totals, noise included: {health['unusedCount']} unused, "
                      f"{health['undeclaredCount']} undeclared, {health['misDeclaredCount']} misdeclared, "
                      f"{health['runtimeOnlyCount']} runtimeOnly, {health['compileOnlyCount']} compileOnly, "
                      f"over {health['projectCount']} projects."]
    return lines + [""]


def report_real(rows, context):
    lines = ["## Findings by module", "",
             "Ordinary libraries (`gradle/libs.versions.toml` and what they bring transitively) and dependencies between "
             "the build's own modules. Evidence is the plugin's reason for the dependency's place.", ""]
    by_project = {}
    for row in rows:
        if row["category"] == "real":
            by_project.setdefault(row["project"], []).append(row)
    if not by_project:
        return lines + ["Nothing.", ""]
    for project in sorted(by_project, key=module_order):
        lines += [f"### `{project}`", "", "| Advice | Dependency | Configuration | Evidence |",
                  "|--------|------------|---------------|----------|"]
        for row in sorted(by_project[project],
                          key=lambda r: (KIND_ORDER[r["kind"]], r["entry"]["coordinates"]["identifier"])):
            text = row["evidence"] + (f". **{row['note']}**" if row["note"] else "")
            lines.append(f"| {row['kind']} | {context.describe(row['entry']['coordinates']['identifier'])} | "
                         f"{configuration_change(row['entry'])} | {text} |")
        lines.append("")
    return lines


def module_sources(directory, env, kind="src"):
    roots = [directory / kind, directory / "branches" / env / kind]
    return [p for r in roots if r.is_dir() for p in r.rglob("*") if p.suffix in (".kt", ".java")]


def missing_descriptor_classes(directory, env):
    """Classes the module's descriptors register that no source of this environment defines."""
    sources = module_sources(directory, env)
    defined = {f"{m.group(1)}.{p.stem}" for p in sources
               for m in [re.search(r"^package\s+([\w.]+)", p.read_text(encoding="utf-8", errors="replace"), re.M)] if m}
    missing = set()
    for root in (directory / "resources", directory / "branches" / env / "resources"):
        for descriptor in root.glob("*.xml") if root.is_dir() else []:
            text = descriptor.read_text(encoding="utf-8", errors="replace")
            package = re.search(r'<idea-plugin[^>]*\bpackage="([^"]+)"', text)
            if not package:
                continue
            for name in re.findall(r'\b(?:implementation|implementationClass|serviceImplementation|class)="([\w.$]+)"', text):
                if name.startswith(package.group(1) + ".") and name.split("$")[0] not in defined:
                    missing.add(name)
    return sorted(missing)


def report_plugins(plugin_rows, context):
    if not plugin_rows:
        return []
    lines = ["## Redundant Gradle plugins", "",
             "`common-conventions` applies Kotlin to every project, also to these, which have no Kotlin sources in this "
             "environment. Removing it would take an opt-out in the convention plugin. A module without classes whose "
             "descriptor still registers some is worth a look.", "",
             "| Module | Plugin | Sources here | Descriptor classes not in this environment | Reason |",
             "|--------|--------|-------------:|---------------------------------------------|--------|"]
    for project, plugin, reason in plugin_rows:
        directory = context.dirs.get(project)
        sources = len(module_sources(directory, context.env)) if directory else 0
        missing = ", ".join(f"`{c}`" for c in missing_descriptor_classes(directory, context.env)) if directory else ""
        other = sorted(d.parent.name for d in directory.glob("branches/*/src")) if directory else []
        where = f" (sources only in `branches/{{{','.join(other)}}}/src`)" if other and not sources else ""
        lines.append(f"| `{project}` | `{plugin}` | {sources}{where} | {missing or '-'} | {reason} |")
    return lines + [""]


def report_duplicates(advice):
    """Duplicate classes, grouped by the set of dependencies that have them; platform-only sets just counted."""
    groups, platform_only = {}, {}
    for project, item in advice.items():
        for d in item.get("warning", {}).get("duplicateClasses", []):
            identifiers = tuple(sorted(x["identifier"] for x in d.get("dependencies", [])))
            if all(i.startswith(PLATFORM_PREFIXES) for i in identifiers):
                platform_only[project] = platform_only.get(project, 0) + 1
                continue
            key = (identifiers, d.get("classpathName", "?"))
            groups.setdefault(key, {}).setdefault(project, set()).add(d.get("className", "?"))
    if not groups and not platform_only:
        return []
    lines = ["## Duplicate classes on a classpath", "",
             "Classes of a library this build declares that another dependency also has, so the classpath order "
             "decides which one is used. Mostly libraries the IDE bundles too. "
             f"Not listed: {sum(platform_only.values())} duplicates between IntelliJ Platform artifacts only "
             "(`bundledModule:` jars are also part of `localIde:`), in "
             f"{len(platform_only)} modules.", "",
             "| Dependencies with the same classes | Classpath | Classes | Modules |",
             "|------------------------------------|-----------|--------:|---------|"]
    for (identifiers, classpath), projects in sorted(groups.items(), key=lambda kv: -max(len(c) for c in kv[1].values())):
        names = ", ".join(f"`{p}`" for p in sorted(projects, key=module_order))
        classes = max(len(c) for c in projects.values())
        lines.append(f"| {', '.join(f'`{i}`' for i in identifiers)} | {classpath} | {classes} | {names} |")
    return lines + [""]


def report_conventions(rows, context):
    groups = {}
    for row in rows:
        if row["category"] == "convention":
            identifier = row["entry"]["coordinates"]["identifier"]
            key = (context.conventions[identifier], identifier, row["kind"], configuration_change(row["entry"]))
            groups.setdefault(key, []).append(row["project"])
    if not groups:
        return []
    lines = ["## Test dependencies of the convention plugins", "",
             "Declared by a convention plugin in every module that applies it, not by the module, so the advice "
             "repeats per module. The tests of most modules extend hs-core's test base classes (`EduTestCase` uses "
             "`mockk`, `mockwebserver` and, through `EduTestServiceStateHelper`, `classgraph`), and the IDE's JUnit "
             "support loads `opentest4j` and `junit` by reflection: the plugin sees neither through the `testOutput` "
             "class directories. So for most modules these can become `testRuntimeOnly` at most, not be removed.", "",
             "| Convention | Dependency | Advice | Configuration | Modules |",
             "|------------|------------|--------|---------------|---------|"]
    for (convention, identifier, kind, change), projects in sorted(groups.items()):
        names = ", ".join(f"`{p}`" for p in sorted(projects, key=module_order))
        lines.append(f"| `{convention}` | {context.describe(identifier)} | {kind} | {change} | "
                     f"{len(projects)}: {names} |")
    return lines + [""]


def report_catalog(unused):
    if not unused:
        return []
    return ["## Version catalog entries no build script uses", "",
            "Not from the plugin: libraries of `gradle/libs.versions.toml` that no `*.gradle.kts` or buildSrc file "
            "refers to.", ""] + [f"- `{alias}`" for alias in unused] + [""]


def report_noise(rows, context):
    lines = ["## Noise", "", "Not findings; listed so they can be checked.", ""]
    for category, explanation in NOISE.items():
        grouped = {}
        for row in rows:
            if row["category"] == category:
                key = (row["entry"]["coordinates"]["identifier"], row["kind"], configuration_change(row["entry"]),
                       row["note"])
                grouped.setdefault(key, []).append(row["project"])
        if not grouped:
            continue
        lines += [f"### {category}", "", explanation, "", "| Dependency | Advice | Configuration | Modules |",
                  "|------------|--------|---------------|---------|"]
        for (identifier, kind, change, note), projects in sorted(grouped.items()):
            names = ", ".join(f"`{p}`" for p in sorted(projects, key=module_order))
            lines.append(f"| `{identifier}`{f' ({note})' if note else ''} | {kind} | {change} | {names} |")
        lines.append("")
    return lines


def main():
    args = parse_args()
    out = Path(args.out).resolve()
    logs = out / "dependency-analysis" / "logs"
    logs.mkdir(parents=True, exist_ok=True)
    run_file = out / "dependency-analysis" / "run.json"
    meta = json.loads(run_file.read_text(encoding="utf-8")) if run_file.exists() else {}
    env = args.env or meta.get("env") or read_properties(ROOT / "gradle.properties")["environmentName"]
    sha = git("rev-parse", "HEAD")

    if "analyze" in args.steps:
        log(f"buildHealth of environment {env}, commit {sha[:9]}, plugin {args.version}")
        started = time.monotonic()
        meta = step_analyze(args, env, sha, out, logs)
        meta["minutes"] = round((time.monotonic() - started) / 60, 1)
        run_file.write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")
    if meta.get("commit") and meta["commit"] != sha:
        log(f"note: the saved results are of commit {meta['commit'][:9]}, HEAD is {sha[:9]}")

    if "report" in args.steps:
        step_report(out, meta)


if __name__ == "__main__":
    main()
