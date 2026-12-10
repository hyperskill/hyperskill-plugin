"""Records the public Hyperskill API data a UI test's mock server serves for a project.

The UI tests (intellij-plugin/testUi) start the IDE against a local mock of the Hyperskill API, so they need no account
and see the same data every run. This script fetches what the plugin requests when it opens a project, anonymously:

    python scripts/ui-tests/record_hyperskill_fixtures.py 113 220

and writes it to intellij-plugin/testUiResources/hyperskill/project-<id>/:
    project.json            GET /api/projects/<id>
    stages.json             GET /api/stages?project=<id>
    steps.json              GET /api/steps?ids=<the stages' steps>
    additional_files.json   GET /api/projects/<id>/additional-files/additional_files.json

Values that belong to the requesting user (progress, timestamps) are reset, so a new recording only differs where the
project itself changed.
"""
import argparse
import json
import pathlib
import sys
import urllib.request

BASE = "https://hyperskill.org"
ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / "intellij-plugin" / "testUiResources" / "hyperskill"

# Fields of a step that describe the requesting user or change on every request
USER_STEP_FIELDS = {
    "is_completed": False, "is_skipped": False, "is_abandoned": False, "is_cribbed": False, "is_next": False,
    "is_recommended": False, "last_completed_at": None, "progress_updated_at": None, "can_see_admin_toolbar": False,
}


def get(path: str) -> dict:
    request = urllib.request.Request(BASE + path, headers={"Accept": "application/json", "User-Agent": "ui-test-fixtures"})
    with urllib.request.urlopen(request, timeout=60) as response:
        return json.load(response)


def write(directory: pathlib.Path, name: str, data: dict) -> None:
    directory.mkdir(parents=True, exist_ok=True)
    text = json.dumps(data, indent=2, ensure_ascii=False, sort_keys=True) + "\n"
    # newline: on Windows text mode would write CRLF
    (directory / name).write_text(text, encoding="utf-8", newline="\n")


def record(project_id: int) -> None:
    directory = OUT / f"project-{project_id}"
    project = get(f"/api/projects/{project_id}")
    stages = get(f"/api/stages?project={project_id}&page=1&page_size=100")
    step_ids = [stage["step"] for stage in stages["stages"]]
    steps = get(f"/api/steps?ids={','.join(map(str, step_ids))}&page=1&page_size=100")
    additional_files = get(f"/api/projects/{project_id}/additional-files/additional_files.json")

    for stage in stages["stages"]:
        stage["is_completed"] = False
    for step in steps["steps"]:
        step.update({key: value for key, value in USER_STEP_FIELDS.items() if key in step})
    for item in project["projects"]:
        item.pop("progress", None)

    write(directory, "project.json", project)
    write(directory, "stages.json", stages)
    write(directory, "steps.json", steps)
    write(directory, "additional_files.json", additional_files)
    print(f"project {project_id}: {project['projects'][0]['title']!r}, {len(step_ids)} stages -> {directory.relative_to(ROOT)}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("project_ids", type=int, nargs="+")
    for project_id in parser.parse_args().project_ids:
        record(project_id)
    return 0


if __name__ == "__main__":
    sys.exit(main())
