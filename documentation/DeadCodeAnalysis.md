# Dead-code analysis: which plugin code nothing uses

[`scripts/dead-code/dead_code.py`](../scripts/dead-code/dead_code.py) combines two sources:

- the IDE's unused-code inspection, run headless on the whole Gradle project with the Plugin DevKit plugin, so that
  classes registered in `plugin.xml` count as used;
- test coverage from the JaCoCo agent of [`scripts/coverage.init.gradle.kts`](../scripts/coverage.init.gradle.kts).

The result is a list of candidates for removal, not a verdict: see [Reading the report](#reading-the-report).

## Running

```shell
python3 scripts/dead-code/dead_code.py
```

- Needs Python 3.8+, about an hour, a few GB of disk for the worktrees, and memory for a 16 GB IDE heap (`--heap`).
- Works in git worktrees of `HEAD` under `.claude/worktrees/dead-code-*`, so the checkout and its builds are not
  touched, and uncommitted changes are not analyzed. The worktrees are removed at the end; `--keep-worktrees` keeps
  them and their builds for a faster rerun.
- Analyzes the `environmentName` of `gradle.properties`; `--env 262` analyzes another one.
- Plugin DevKit is not bundled with IntelliJ IDEA, so the inspection runs in the IDE of the environment that a DevKit
  installed on this machine was built for. The script looks in the JetBrains config directories (for example
  `%APPDATA%\JetBrains\IntelliJIdea2026.1\plugins\devkit`) and picks one that loads in the IDE of an environment of
  this build. `--devkit <dir>` and `--runner-env 261` choose them explicitly.
- `--steps tests,inspect,report` runs part of it. `--steps report` rebuilds the report from the saved results.

Output, in `build/reports/dead-code/`:

| File                                         | What                                                                  |
|----------------------------------------------|-----------------------------------------------------------------------|
| `dead-code-report.md`                        | The summary and the tables below                                      |
| `findings.csv`                               | Every finding, unused parameters included                             |
| `untested-files.csv`                         | Source files no test executes                                         |
| `test-coverage/`                             | The JaCoCo report of the tests (`index.html`, `coverage.xml`)         |
| `inspection/with-tests`, `without-tests`     | Raw inspection results                                                |
| `logs/`                                      | Gradle and IDE logs of every step                                     |
| `run.json`                                   | Environment, commits, DevKit version and test counts of the last run |

## What the steps do

1. **tests**: every test task runs with the JaCoCo agent, then `testCoverageReport` builds the coverage report.
   Failing tests don't stop it: coverage of the rest is still collected.
2. **inspect**: a sandbox IntelliJ IDEA (`runIdea` with
   [`inspect.init.gradle.kts`](../scripts/dead-code/inspect.init.gradle.kts)) runs headless:
   - `warmup --project-dir=<target>` imports the Gradle project and indexes it. `inspect` alone doesn't wait for the
     import and would inspect a project without modules;
   - `inspect <target> inspection-profile.xml <out>` runs only `UnusedDeclaration` (global, by reachability from entry
     points; tests are not entry points) and Kotlin `UnusedSymbol` (by references, test usages count);
   - every `testSrc` directory is deleted and `inspect` runs again. What only this second run finds is used only by
     tests.
3. **report**: [`report.py`](../scripts/dead-code/report.py) keeps the findings in main sources (`src`,
   `branches/<env>/src`), sorts them into categories and adds the size and whether a test executed them.

## Reading the report

| Category                     | Means                                                          | Usually                                                   |
|------------------------------|----------------------------------------------------------------|-----------------------------------------------------------|
| Unused                       | Nothing references it, tests included                          | Remove                                                    |
| Used only by tests           | Only tests reference it                                        | Remove with its tests, or move a test helper to `testSrc` |
| Flagged but probably used    | A Jackson mixin, or the name occurs in another platform branch | Keep, check by hand                                       |
| Files that no test runs      | Reachable, but no test executes it                             | The [runtime walkthrough](RuntimeCoverage.md) decides     |

Before removing something, search for its name once more. The inspection does not see:

- **reflection by name**: Jackson (de)serialization of the course format and API classes outside the mixins, XML
  serialization of settings states (`PersistentStateComponent`), `ServiceLoader` (`META-INF/services`),
  `Class.forName` and `MethodHandles` lookups;
- **other platform branches**: only `branches/<env>/src` is compiled into the analyzed project; `branches/*/src` of
  the other environments are matched by name, which is coarse. To be sure, analyze those environments with `--env`;
- `buildSrc` and the Gradle build.

"Tests ran it" is `yes` when a test executed the flagged code. For code nothing references, find out how it ran:
reflection or a framework call means it is used, a static initializer of its class means nothing.

## Against the plugin at work

The report is static: what the inspection sees, and what the unit tests run. Coverage of the plugin at work, from the
[UI tests](UiTests.md#coverage) or a [manual session](RuntimeCoverage.md), adds what neither sees:

```shell
python scripts/dead-code/compare_runtime.py --static build/reports/dead-code \
    --runtime build/reports/coverage/263/ui-tests/coverage.xml --out build/reports/dead-code/runtime-comparison.md
```

- a finding that ran is used, by reflection, an extension point or serialization, and is not removable;
- a file no test runs that ran in the IDE is used, and is worth a test;
- what ran in neither stays a candidate: the scenarios cover only part of the plugin.

Both reports must be built from the same sources, since lines are matched by number.

## When it fails

- `logs/idea-*.log` is the sandbox IDE's log of each step; `logs/warmup.log` and `logs/inspect-*.log` are Gradle's.
- "found no module sources": the Gradle import in `warmup` didn't finish. Look for the import error in
  `logs/idea-warmup.log` (for example, a JDK the Gradle import can't find).
- The IDE heap: `intellij-plugin/build.gradle.kts` passes `-Xmx2g` to every `runIde` task; the init script removes it
  and sets `--heap`. `jvmArgs` or `maxHeapSize` set from outside don't win over the IntelliJ Platform Gradle Plugin,
  which is why the init script uses an argument provider.
- A new worktree hashes the cached IDEs on its first Gradle run, which takes several minutes with no output.
