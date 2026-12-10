"""Compares the dead-code report with coverage of the plugin running in a real IDE.

The dead-code report (scripts/dead-code/dead_code.py) is static: the inspection plus the coverage of the unit tests.
A coverage file of the plugin at work (the UI tests, `uiTestCoverageReport`, or a manual session, `coverageReport`,
see documentation/RuntimeCoverage.md) answers what neither of them can:

- which code the inspection calls unused, or used by tests only, did run in the IDE: reflection, extension points,
  serialization and other uses the inspection can't see. Such findings are not removable;
- which code no unit test reaches did run, and how much of it.

    python scripts/dead-code/compare_runtime.py --static build/reports/dead-code \
        --runtime build/reports/coverage/263/ui-tests/coverage.xml --out build/reports/dead-code/runtime-comparison.md

Both must come from the same sources: line numbers are matched as they are.
"""
import argparse
import collections
import csv
import os
import pathlib
import sys
import xml.etree.ElementTree as ET

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from report import Coverage, size_and_tested, source_key  # noqa: E402

CATEGORIES = ("unused", "tests-only", "unused-parameter")


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--static", required=True, type=pathlib.Path, help="the dead-code report directory")
    parser.add_argument("--runtime", required=True, type=pathlib.Path, help="coverage.xml of the plugin running in the IDE")
    parser.add_argument("--runtime-name", default="UI tests", help="what the runtime coverage is of, for the report")
    parser.add_argument("--out", required=True, type=pathlib.Path)
    return parser.parse_args()


def covered_lines(path):
    """source path -> (lines with code, covered lines), from the per-line data of a JaCoCo XML report"""
    result = {}
    for package in ET.parse(path).getroot().iter("package"):
        for source in package.iter("sourcefile"):
            lines, covered = set(), set()
            for line in source.iter("line"):
                number = int(line.get("nr"))
                lines.add(number)
                if int(line.get("ci")) > 0:
                    covered.add(number)
            result[f"{package.get('name')}/{source.get('name')}"] = (lines, covered)
    return result


def percent(part, whole):
    return f"{100 * part / whole:.1f}%" if whole else "-"


def table(header, rows):
    out = ["| " + " | ".join(header) + " |", "|" + "---|" * len(header)]
    out += ["| " + " | ".join(str(cell) for cell in row) + " |" for row in rows]
    return out


def main():
    args = parse_args()
    unit = covered_lines(args.static / "test-coverage" / "coverage.xml")
    runtime = covered_lines(args.runtime)
    runtime_methods = Coverage(args.runtime)

    # Line coverage: what the unit tests reach, what the IDE run reaches, and what only the IDE run reaches
    totals = collections.Counter()
    by_package = collections.defaultdict(collections.Counter)
    only_runtime_files = []
    for source in sorted(set(unit) | set(runtime)):
        lines = unit.get(source, (set(), set()))[0] | runtime.get(source, (set(), set()))[0]
        by_unit = unit.get(source, (set(), set()))[1]
        by_runtime = runtime.get(source, (set(), set()))[1]
        package = source.rsplit("/", 1)[0]
        for counter in (totals, by_package[package]):
            counter["lines"] += len(lines)
            counter["unit"] += len(by_unit)
            counter["runtime"] += len(by_runtime)
            counter["either"] += len(by_unit | by_runtime)
            counter["runtime only"] += len(by_runtime - by_unit)
        if by_runtime - by_unit:
            only_runtime_files.append((len(by_runtime - by_unit), len(lines), source))

    # Findings of the inspection that ran in the IDE
    with open(args.static / "findings.csv", encoding="utf-8") as f:
        findings = [row for row in csv.DictReader(f) if row["category"] in CATEGORIES]
    ran = []
    checked = collections.Counter()
    for finding in findings:
        finding = dict(finding, line=int(finding["line"]))
        if finding["category"] == "unused-parameter":
            continue  # a parameter has no coverage of its own
        _, executed = size_and_tested(finding, runtime_methods)
        checked[(finding["category"], executed)] += 1
        if executed == "yes":
            ran.append(finding)

    # Files no unit test reaches at all, and what the IDE run did with them
    with open(args.static / "untested-files.csv", encoding="utf-8") as f:
        untested = list(csv.DictReader(f))
    untested_ran = [row for row in untested if runtime.get(row["source"], (set(), set()))[1]]

    name = args.runtime_name
    out = [f"# Dead-code report against {name}", ""]
    out += [f"Static report: `{args.static}`. Runtime coverage: `{args.runtime}`.", ""]
    out += ["## Line coverage", ""]
    out += table(
        ["", "lines", "unit tests", name, "either", f"{name} only"],
        [["all modules", totals["lines"], percent(totals["unit"], totals["lines"]), percent(totals["runtime"], totals["lines"]),
          percent(totals["either"], totals["lines"]), totals["runtime only"]]],
    )
    out += ["", f"Packages where {name} reach the most lines no unit test does:", ""]
    top_packages = sorted(by_package.items(), key=lambda item: -item[1]["runtime only"])[:15]
    out += table(
        ["package", "lines", "unit tests", name, f"{name} only (lines)"],
        [[f"`{package}`", c["lines"], percent(c["unit"], c["lines"]), percent(c["runtime"], c["lines"]), c["runtime only"]]
         for package, c in top_packages if c["runtime only"]],
    )

    out += ["", "## Findings of the inspection that ran", ""]
    out += [f"Each finding's method or class was looked up in the {name} coverage: `yes` ran, `no` didn't, "
            "`?` has no such method in the report (an inlined function, a constant, an annotation...).", ""]
    out += table(["category", "ran", "didn't run", "not in the report"],
                 [[c, checked[(c, "yes")], checked[(c, "no")], checked[(c, "?")]] for c in ("unused", "tests-only")])
    if ran:
        out += ["", "These are used outside the tests: keep them, and see why the inspection missed the use.", ""]
        out += table(["category", "element", "kind", "place"],
                     [[r["category"], f"`{r['element']}`", r["kind"], f"`{r['rel']}:{r['line']}`"] for r in ran])

    out += ["", "## Files no unit test reaches", ""]
    out += [f"{len(untested)} files, {sum(int(r['lines']) for r in untested)} lines. {name} ran code in {len(untested_ran)} of them:", ""]
    out += table(["file", "lines", f"covered by {name}"],
                 [[f"`{r['source']}`", r["lines"], len(runtime[r["source"]][1])]
                  for r in sorted(untested_ran, key=lambda r: -len(runtime[r["source"]][1]))[:40]])

    out += ["", f"## Files where {name} add the most", ""]
    out += table(["file", "lines", f"{name} only"],
                 [[f"`{source}`", total, extra] for extra, total, source in sorted(only_runtime_files, reverse=True)[:25]])

    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text("\n".join(out) + "\n", encoding="utf-8", newline="\n")
    print(f"{args.out}: {name} cover {totals['runtime']} lines, {totals['runtime only']} of them no unit test covers; "
          f"{len(ran)} findings ran")
    return 0


if __name__ == "__main__":
    sys.exit(main())
