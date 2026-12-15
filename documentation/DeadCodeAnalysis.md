# Dead-code analysis: which plugin code nothing uses

[`scripts/dead-code/dead_code.py`](../scripts/dead-code/dead_code.py) combines two sources:

- the IDE's unused-code inspection, run headless on the whole Gradle project with the Plugin DevKit plugin, so that
  classes registered in `plugin.xml` count as used;
- test coverage from the JaCoCo agent of [`scripts/coverage.init.gradle.kts`](../scripts/coverage.init.gradle.kts).

The result is a list of candidates for removal, not a verdict: see [Reading the report](#reading-the-report).
Three more scripts look where the inspection doesn't ([Other signals](#other-signals)), and
[Removing a candidate](#removing-a-candidate) is how to check a removal before it goes into a pull request.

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
   - `warmup --project-dir=<target>` imports the Gradle project and indexes it, which takes about a quarter of an
     hour the first time;
   - `inspect` waits for imports and indexing before it starts, because the init script turns on the registry key
     `ide.inspect.activity.based.inspections.enabled` (see [When it fails](#when-it-fails));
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

## Other signals

Each script writes to `build/reports/dead-code/` and needs only the Python standard library.

### What Hyperskill serves

```shell
python scripts/dead-code/hyperskill_usage.py              # about 1250 requests and 11 minutes, then cached
python scripts/dead-code/hyperskill_usage.py --offline    # the report again from the cache
```

Code can be reachable and still never run, because the data it handles doesn't exist. The script reads the public
Hyperskill API anonymously: every project, stage, topic and step by id range, hidden and deprecated ones included. It
counts them by language, environment and step type and sets the counts against the plugin code for each:
`HyperskillLanguages`, the Hyperskill environments, the step types the plugin turns into tasks, and the configurator
registrations. `hyperskill-usage.md` lists the plugin support the server never uses, with the code it would free, and
the data the server sends that the plugin can't open.

Part of the mapping from code to server data is a table in the script (`FAMILIES`, `CANDIDATES`): update it when a
language module is added or removed. The API shows what exists, not what learners open: usage needs the server's
statistics.

### Resources and registrations

```shell
python scripts/dead-code/unused_resources.py              # a few seconds
```

`unused-resources.md` lists what the inspection doesn't see:
- bundle keys and orphan translations;
- icons and other resource files, with their `_dark`/`@2x` variants and new-UI mappings;
- actions that no menu, toolbar, shortcut or code reaches;
- extension points without implementations, and registry keys;
- notification groups, services, listeners and `PropertiesComponent` keys.

Names that code may build at run time are listed as "maybe-dynamic" for review, not removal. A resource referenced
only from dead code still counts as used: run the script again after a removal (see below).

### Gradle dependencies

```shell
python scripts/dead-code/dependency_analysis.py           # about 12 minutes, in a worktree of HEAD
```

The script runs the [Dependency Analysis Gradle Plugin](https://github.com/autonomousapps/dependency-analysis-gradle-plugin)
(`buildHealth`) for one environment. The plugin has to share a classloader with the Kotlin Gradle Plugin of
`buildSrc`, so the script applies it through `buildSrc` in a temporary worktree. `dependency-analysis.md` separates
the advice that matters (library and project dependencies) from this build's noise:
- `intellijPlatform { }` dependencies, which the plugin doesn't judge;
- the packaging module `:intellij-plugin`;
- the test dependencies every module gets from the convention plugin;
- the `testOutput` class directories it can't attribute.

## Removing a candidate

A finding is a candidate until the code is gone and everything still builds:

1. Before deleting, search for the name once more: reflection (Jackson, XML-serialized settings, `META-INF/services`)
   and the other platform branches. The report can be days old, so check the code hasn't changed since its commit.
   Don't trust its line counts for multi-line declarations: delete the whole declaration with its KDoc.
2. Compile main and test sources on every environment, since `branches/<env>/src` differ:
   ```shell
   for env in 252 253 261 262 263; do ./gradlew testClasses --continue -PenvironmentName=$env; done
   ```
   The compiler names what still uses a removed declaration: put that one back instead of bisecting.
3. Run the CI tests, the tests of the modules you touched, and `verifyPlugin` on one environment.
4. Run `unused_resources.py` again and compare it with the run before the removal. Bundle keys, icons and their
   new-UI mappings that only the removed code used are now unused: remove them too, with their translations. Unused
   imports and private helpers are left behind as well.

## When it fails

- `logs/idea-*.log` is the sandbox IDE's log of each step; `logs/warmup.log` and `logs/inspect-*.log` are Gradle's.
- "found nothing in intellij-plugin/hs-core/src": the Gradle import in `warmup` didn't finish. Look for the import
  error in `logs/idea-warmup.log` (for example, a JDK the Gradle import can't find).
- "stopped before it analyzed anything": `inspect` wrote only `.descriptions.xml`, and its log has no
  `Scanning scope…`. The inspection task threw, and `inspect` doesn't report it: it ignores the task's result. In
  December 2026 it was an `IndexNotReadyException`: a reopened project applies its cached Gradle model and indexes the
  changes, and `inspect` checked the project's JDK in dumb mode. The registry key in the init script now makes it
  wait. To see such an exception, add `-Xlog:exceptions=info` to the IDE's arguments in the init script, and look in
  `logs/inspect-*.log` for the exception thrown out of `InspectionApplicationBase$4.run`.
- The IDE heap: `intellij-plugin/build.gradle.kts` passes `-Xmx2g` to every `runIde` task; the init script removes it
  and sets `--heap`. `jvmArgs` or `maxHeapSize` set from outside don't win over the IntelliJ Platform Gradle Plugin,
  which is why the init script uses an argument provider.
- A new worktree hashes the cached IDEs on its first Gradle run, which takes several minutes with no output.
