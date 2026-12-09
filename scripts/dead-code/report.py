#!/usr/bin/env python3
"""Build the dead-code report from two inspection runs and the test coverage.

Inputs (dead_code.py produces them; see documentation/DeadCodeAnalysis.md):
  --with-tests DIR     inspection results (UnusedSymbol.xml, unused.xml) with test sources present
  --without-tests DIR  the same with every testSrc directory removed
  --coverage FILE      JaCoCo coverage.xml of the test run (`testCoverageReport`)
  --sources DIR        the checkout the analysis ran on, to look into the other platform branches

Categories:
  unused            flagged with test sources present: nothing uses it, tests included
  tests-only        flagged only once the tests are gone: only tests use it
  unused-parameter  parameters, listed in findings.csv only

Writes findings.csv, untested-files.csv and dead-code-report.md to --out. Standard library only.

Usage:
  report.py --with-tests out/inspection/with-tests --without-tests out/inspection/without-tests \
            --coverage out/test-coverage/coverage.xml --sources . --env 263 --out out
"""
import argparse
import collections
import csv
import os
import re
import xml.etree.ElementTree as ET

SKIP_DIRS = {"build", ".gradle", ".git", ".idea", ".intellijPlatform", ".kotlin", "node_modules", ".claude", ".codegraph"}
CLASS_KINDS = {"class", "object", "interface", "enum", "abstract", "companion", "annotation"}
# Names too common to say anything when they occur in another platform branch
GENERIC_NAMES = {"project", "name", "value", "data", "id", "type", "constructor"}


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--with-tests", required=True)
    parser.add_argument("--without-tests", required=True)
    parser.add_argument("--coverage", required=True)
    parser.add_argument("--sources", required=True)
    parser.add_argument("--env", required=True, help="environmentName the analysis ran for, e.g. 263")
    parser.add_argument("--inspector", default="IntelliJ IDEA", help="the IDE that ran the inspection, for the report text")
    parser.add_argument("--out", required=True)
    return parser.parse_args()


def short(path):
    return path.replace("intellij-plugin/", "").replace("src/org/hyperskill/academy/", "…/")


def module_of(rel):
    parts = rel.split("/")
    if parts[0] != "intellij-plugin":
        return parts[0]
    if parts[1] in ("hs-features", "hs-Cpp", "hs-sql") and parts[2] not in ("src", "resources", "testSrc", "branches"):
        return "/".join(parts[1:3])
    return parts[1]


def is_main_source(rel, env):
    if not rel.endswith((".kt", ".java")) or rel.startswith("buildSrc/") or "/testSrc/" in rel:
        return False
    if "/branches/" in rel:
        return f"/branches/{env}/src/" in rel
    return "/src/" in rel


def load_findings(directory, env):
    found = {}
    for name in ("UnusedSymbol.xml", "unused.xml"):
        path = os.path.join(directory, name)
        if not os.path.exists(path):
            raise SystemExit(f"missing {path}: did the inspection run finish?")
        for problem in ET.parse(path).getroot().iter("problem"):
            rel = (problem.findtext("file") or "").replace("file://$PROJECT_DIR$/", "")
            if not is_main_source(rel, env):
                continue
            desc = re.sub(r"<[^>]+>", "", problem.findtext("description") or "").replace("&nbsp;", " ")
            entry_point = problem.find("entry_point")
            fqname = entry_point.get("FQNAME") if entry_point is not None else ""
            element = problem.findtext("highlighted_element") or ""
            if not element and fqname:  # Java problems on classes and fields carry the name only in FQNAME
                element = re.split(r"[ .$]", fqname.split("(")[0].strip())[-1]
            key = (rel, int(problem.findtext("line") or 0), element)
            found.setdefault(key, {"rel": rel, "line": key[1], "element": element, "description": desc,
                                   "kind": desc.split(" ", 1)[0].lower(), "tool": name[:-4]})
    return found


def branch_tokens(sources, env):
    """Identifiers used in the sources of the other platform branches: code they use is not dead."""
    tokens = collections.defaultdict(set)
    for dirpath, dirnames, filenames in os.walk(sources):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS]
        rel = os.path.relpath(dirpath, sources).replace(os.sep, "/")
        match = re.search(r"/branches/(\d+)/src(/|$)", "/" + rel)
        if not match or match.group(1) == env:
            continue
        for filename in filenames:
            if filename.endswith((".kt", ".java")):
                with open(os.path.join(dirpath, filename), encoding="utf-8", errors="replace") as fh:
                    for token in set(re.findall(r"[A-Za-z_][A-Za-z0-9_]*", fh.read())):
                        tokens[token].add(match.group(1))
    return tokens


class Coverage:
    """Line counters of the JaCoCo report, by source file, by class and by method."""

    def __init__(self, path):
        self.methods = collections.defaultdict(list)    # (source path, method name) -> [(first line, missed, covered)]
        self.classes = collections.defaultdict(list)    # (source path, simple class name) -> [(missed, covered)]
        self.files = collections.defaultdict(lambda: [0, 0])  # source path -> [missed, covered]
        for package in ET.parse(path).getroot().iter("package"):
            for cls in package.iter("class"):
                source = f"{package.get('name')}/{cls.get('sourcefilename')}"
                counter = self._lines(cls)
                if counter is None:
                    continue
                self.files[source][0] += counter[0]
                self.files[source][1] += counter[1]
                for part in cls.get("name").split("/")[-1].split("$"):
                    self.classes[(source, part)].append(counter)
                for method in cls.iter("method"):
                    lines = self._lines(method)
                    if lines is not None:
                        self.methods[(source, method.get("name"))].append((int(method.get("line") or 0), *lines))

    @staticmethod
    def _lines(element):
        counter = next((c for c in element.findall("counter") if c.get("type") == "LINE"), None)
        return None if counter is None else (int(counter.get("missed")), int(counter.get("covered")))

    def method_near(self, source, names, line):
        """The method with one of these names that starts closest to the line: getters of two classes in one file differ."""
        candidates = [m for name in names for m in self.methods.get((source, name), [])]
        if not candidates:
            return []
        return [min(candidates, key=lambda m: (abs(m[0] - line), m[0] < line))[1:]]


def source_key(rel):
    return re.sub(r"^.*?/src/", "", rel)


def size_and_tested(finding, coverage):
    """Approximate size in lines, and whether a test executed it: yes, no, or ? when the report has no such method."""
    key = source_key(finding["rel"])
    name, kind = finding["element"], finding["kind"]
    if kind in CLASS_KINDS:
        found = coverage.classes.get((key, name), [])
    elif kind in ("function", "method"):
        found = coverage.method_near(key, [name], finding["line"])
    elif kind == "constructor":
        found = coverage.method_near(key, ["<init>"], finding["line"])
    else:
        # Serialization calls the getter, deserialization (Jackson, settings states) the setter
        cap = name[:1].upper() + name[1:]
        found = (coverage.method_near(key, ["get" + cap, "is" + cap, name], finding["line"])
                 + coverage.method_near(key, ["set" + cap, "set" + cap[2:] if name.startswith("is") else ""], finding["line"]))
    if not found:
        return 1, "?"
    lines = max(sum(m + c for m, c in found), 1)
    return lines, "yes" if any(c for _, c in found) else "no"


def note(finding, tokens):
    notes = []
    if "/json/mixins/" in finding["rel"] or "Mixin" in os.path.basename(finding["rel"]):
        notes.append("Jackson mixin: matched by name, likely false positive")
    if finding["element"].startswith("withMock") or finding["element"] in ("setFeatureEnabled",):
        notes.append("test seam")
    name = finding["element"]
    if finding["kind"] == "constructor":
        name = os.path.splitext(os.path.basename(finding["rel"]))[0]
    other = None if name in GENERIC_NAMES else tokens.get(name)
    if other:
        notes.append("used in branches/" + ",".join(sorted(other)))
    return "; ".join(notes)


def table(rows):
    out = ["| Where | What | Lines | Tests ran it | Note |", "|---|---|---:|---|---|"]
    for r in rows:
        out.append(f"| `{short(r['rel'])}:{r['line']}` | {r['description']} | {r['lines']} | {r['tested']} | {r['note']} |")
    return "\n".join(out)


def main():
    args = parse_args()
    os.makedirs(args.out, exist_ok=True)
    with_tests = load_findings(args.with_tests, args.env)
    without_tests = load_findings(args.without_tests, args.env)
    tokens = branch_tokens(args.sources, args.env)
    coverage = Coverage(args.coverage)

    rows = []
    for key, finding in sorted({**without_tests, **with_tests}.items()):
        if finding["kind"] == "parameter":
            category = "unused-parameter"
        elif key in with_tests:
            category = "unused"
        else:
            category = "tests-only"
        lines, tested = size_and_tested(finding, coverage)
        rows.append({**finding, "category": category, "module": module_of(finding["rel"]), "lines": lines,
                     "tested": tested, "note": note(finding, tokens)})

    fields = ["category", "module", "kind", "rel", "line", "element", "description", "lines", "tested", "note", "tool"]
    with open(os.path.join(args.out, "findings.csv"), "w", newline="", encoding="utf-8") as fh:
        writer = csv.DictWriter(fh, fieldnames=fields, extrasaction="ignore")
        writer.writeheader()
        writer.writerows(rows)

    # Reachable but never run by tests
    flagged_classes = {(source_key(r["rel"]), r["element"]) for r in rows
                       if r["kind"] in CLASS_KINDS and r["category"] != "unused-parameter"}
    classes_by_file = collections.defaultdict(set)
    for source, name in coverage.classes:
        classes_by_file[source].add(name)
    untested = []
    for source, (missed, covered) in coverage.files.items():
        if covered == 0 and missed > 0:
            flagged = any((source, name) in flagged_classes for name in classes_by_file[source])
            untested.append((source, missed, flagged))
    untested.sort()
    with open(os.path.join(args.out, "untested-files.csv"), "w", newline="", encoding="utf-8") as fh:
        writer = csv.writer(fh)
        writer.writerow(["source", "lines", "flagged_as_unused"])
        writer.writerows(untested)

    package_untested = collections.Counter()
    package_total = collections.Counter()
    for source, (missed, covered) in coverage.files.items():
        package_total[source.rsplit("/", 1)[0].replace("org/hyperskill/academy/", "")] += missed + covered
    for source, missed, _ in untested:
        package_untested[source.rsplit("/", 1)[0].replace("org/hyperskill/academy/", "")] += missed

    real = [r for r in rows if r["category"] == "unused" and "Jackson" not in r["note"] and "branches/" not in r["note"]]
    tests_only = [r for r in rows if r["category"] == "tests-only" and "branches/" not in r["note"]]
    caveats = [r for r in rows if r["category"] != "unused-parameter" and ("Jackson" in r["note"] or "branches/" in r["note"])]
    params = [r for r in rows if r["category"] == "unused-parameter"]
    total_lines = sum(m + c for m, c in coverage.files.values())
    untested_lines = sum(m for _, m, _ in untested)

    def by_place(r):
        return r["module"], r["rel"], r["line"]

    md = [f"# Dead-code analysis ({args.env})", "",
          f"- Inspection: {args.inspector} headless with Plugin DevKit, `UnusedDeclaration` + Kotlin `UnusedSymbol`, "
          f"on the Gradle project for environment {args.env}.",
          f"- Test coverage: all test tasks with JaCoCo, {len(coverage.files)} source files, {total_lines} lines.",
          "",
          "| Category | Findings | Lines (approx.) |", "|---|---:|---:|",
          f"| Unused: no usages at all, tests included | {len(real)} | {sum(r['lines'] for r in real)} |",
          f"| Used only by tests | {len(tests_only)} | {sum(r['lines'] for r in tests_only)} |",
          f"| Flagged but probably used (Jackson mixins, other platform branches) | {len(caveats)} | – |",
          f"| Unused parameters | {len(params)} | – |",
          f"| Files that no test runs (not flagged as unused) | {sum(1 for u in untested if not u[2])} | "
          f"{sum(m for _, m, f in untested if not f)} |",
          "", "## Unused: no usages at all", "", table(sorted(real, key=by_place)),
          "", "## Used only by tests", "", table(sorted(tests_only, key=by_place)),
          "", "## Flagged but probably used", "", table(sorted(caveats, key=lambda r: (r["rel"], r["line"]))),
          "", "## Packages with the most lines no test runs", "",
          "Reachable from the code but not executed by any test: the runtime walkthrough decides these.", "",
          "| Package | Untested lines | All lines |", "|---|---:|---:|"]
    for package, count in package_untested.most_common(30):
        md.append(f"| `{package}` | {count} | {package_total[package]} |")
    md += ["", "Unused parameters are listed in `findings.csv` (category `unused-parameter`); untested files in "
               "`untested-files.csv`.",
           "", "## How this was made", "",
           "1. All test tasks ran with the JaCoCo agent (`scripts/coverage.init.gradle.kts`, `testCoverageReport`).",
           f"2. A sandbox {args.inspector} with Plugin DevKit imported the project (`warmup`), then ran `inspect` with only "
           "`UnusedDeclaration` and Kotlin `UnusedSymbol` enabled. DevKit resolves `plugin.xml` references, so registered "
           "classes, actions and icons count as used.",
           "3. The inspection ran twice: with test sources, and with every `testSrc` removed. Findings of the second run "
           "only are code used only by tests.",
           f"4. Code in the other platform branches (`branches/*/src`) is matched by name only: something unused on "
           f"{args.env} may still be used there.",
           "",
           "Not covered: `buildSrc`, and reflection by name (Jackson outside the mixins, XML serialization of settings, "
           "`Class.forName`, `ServiceLoader`)."]
    with open(os.path.join(args.out, "dead-code-report.md"), "w", encoding="utf-8") as fh:
        fh.write("\n".join(md) + "\n")

    print(f"unused={len(real)} ({sum(r['lines'] for r in real)} lines) "
          f"tests-only={len(tests_only)} ({sum(r['lines'] for r in tests_only)} lines) "
          f"caveats={len(caveats)} params={len(params)} "
          f"untested files={len(untested)} ({untested_lines} lines of {total_lines})")


if __name__ == "__main__":
    main()
