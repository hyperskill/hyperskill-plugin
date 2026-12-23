# UI tests: the plugin in a real IDE

The tests in [`intellij-plugin/testUi`](../intellij-plugin/testUi) start IntelliJ IDEA with the built plugin through
[IntelliJ IDE Starter](https://github.com/JetBrains/intellij-ide-starter) and work in it through Driver, as a learner
does: open a Hyperskill project from the website, check a stage, solve it, go to the next one. The IDE talks to a mock
of the Hyperskill API, so the tests need no account and see the same data on every run.

| Test (`HyperskillStageTest`)          | Project                           | What it goes through                                                        |
|---------------------------------------|-----------------------------------|-----------------------------------------------------------------------------|
| `java stage checked locally`          | 113, Simple Chat Bot with Java    | JDK setup, Gradle import, hs-test run locally: wrong, then correct; Next    |
| `javascript stage checked remotely`   | 220, Coffee Machine (JavaScript)  | Node.js interpreter, the stage sent to the server: wrong, then correct; Next |
| `javascript stage in free mode`       | 220, Coffee Machine (JavaScript)  | Free IntelliJ IDEA has no Node.js: the website gets 404, the IDE says why   |
| `sql stage checked remotely`          | 272, Library Management System    | `main.sql` sent to the server, which tests it: wrong, then correct; Next    |
| `sql step stage`                      | 358, Databases for Sales          | A `sql` step: `query.sql` sent as the answer, correct; Next                 |
| `next stage from a slow server`       | 272, Library Management System    | The dialog while the next stage's files are loading: cancelled, then waited for |
| `courses before the login`            | None, the courses are made up     | The dialog that opens by itself, its courses in free IDEA and in a paid one |
| `java stage with the assistant`       | 113, Simple Chat Bot with Java    | The [AI assistant](AiAssistantPrototype.md): hints, walkthrough, Next       |
| `topic with the assistant`            | None, a topic made up for it      | Theory, a question, a problem with code and the next topic, with its help   |
| `question about the agent`            | 113, Simple Chat Bot with Java    | What a learner with an AI agent is asked. Needs `-PuiTestAssistant=auto`    |
| `topic without the editor`            | The same topic                    | The editor is hidden on theory and questions, also after reopening          |

Every stage test also checks that the Project tool window shows the course tree, and fails when the IDE reported an
error and blamed the plugin for it (`Plugin to blame` in `idea.log`): a learner would see it in the IDE.

## Running

```shell
./gradlew :intellij-plugin:testUi -PenvironmentName=263
./gradlew :intellij-plugin:testUi -PenvironmentName=263 --tests "*javascript*"
```

`-PuiTestIdeHome` starts an installed IDE of the same platform instead, with its own JBR. That is how the SQL tests
run in DataGrip, which has no Maven artifact the build could extract (`runDataGrip` takes `-PdataGripPath` likewise):

```shell
./gradlew :intellij-plugin:testUi -PenvironmentName=263 -PuiTestIdeHome=<DataGrip home> --tests "*sql*"
```

The tests take two to three minutes once Gradle, the JDK and the course's dependencies are cached. What they need:

- **Platform 263.** The tests are written against Starter and Driver of 2026.3 and were run only there.
- **The IDE the build already has**: the IntelliJ IDEA of `environmentName`, started where the build extracted it,
  with the JBR of the `testUi` task. Starter downloads no IDE.
- **The network**, for the Java project: the Gradle wrapper, hs-test from JitPack and the course's dependencies, and
  the JDK the course needs if the machine has none. They stay where a learner's IDE puts them, outside the build:
  the JDK in `~/.jdks`, Gradle in `GRADLE_USER_HOME`.
- **Node.js on `PATH`**, for the JavaScript project.
- **A desktop the IDE can take.** The IDE window comes to the front, and Starter captures the whole screen when a test
  fails (`full_screen.png` in `log/screenshots` of the test's directory). The tests draw the IDE's own windows after
  each step on every run, which shows nothing else of the screen; whole-screen screenshots of their own they take only
  with `-PuiTestScreenshots=true`. Run them where the screen shows nothing private: a virtual machine, a separate user
  session, CI.
- **One test IDE at a time.** Starter gives every IDE the same ports (11111 for the built-in server, 7777 for JMX).

`java stage with the assistant` and `topic with the assistant` run on prepared replies. With `-PuiTestAssistant=claude`
or `codex` the replies come from this agent, which has to be installed and signed in on the machine: about ten requests
a test on that subscription. The tests then check that every reply arrives, and what they say is in the pictures.

The two tests of a topic choose an answer in the form under the question, and the form is a page in the embedded
browser. The IDE that the build extracts for 2026.2 and 2026.3 has no files of that browser, so there these tests are
skipped. Run them in an installed IntelliJ IDEA: `-PuiTestIdeHome=<its home>`.

Everything a run leaves is in `intellij-plugin/build/ui-tests/`, or in the directory `-PuiTestWorkDir` names. A
short one keeps the test IDE's paths under `MAX_PATH` on Windows when the checkout is deep, such as a worktree in
`.claude/worktrees`:

- `starter/out/ide-tests/tests/<build>/<test>/`: the IDE's config, system and plugins directories, and
  `.../log/idea.log` with `ui-hierarchy/ui.html` (the component tree when the test failed) and `screenshots/` (the
  pictures of the IDE's windows, one folder per step);
- `projects/<test>/`: the course project the IDE created;
- `<test>-requests.txt`: every request the IDE sent to the mock server;
- `allure-results/`: Starter's Allure reports, when it writes any.

### Following a run

While a test runs it prints what the learner does: `[ui-test] <test>` names the test's directories, `[ui-step] ...`
is a step, such as pressing Start in the course dialog or the verdict on a Check, and `[ui-picture] <name>` says the
windows were drawn. The [`ui-tests` skill](../.claude/skills/ui-tests/SKILL.md) runs the tests for an agent: it
starts `testUi` with a short work directory and the main checkout's IDEs, turns these lines into events an agent can
follow while the run goes on, and writes a `result.json` with every test's steps, error and files. It runs the
Playwright UI tests of the VS Code extension the same way.

### Coverage

With [`coverage.init.gradle.kts`](../scripts/coverage.init.gradle.kts) the test IDE runs with the JaCoCo agent, and
each run adds a file to `build/coverage/<environmentName>/ui-tests/`:

```shell
./gradlew -I scripts/coverage.init.gradle.kts :intellij-plugin:testUi -PenvironmentName=263
./gradlew -I scripts/coverage.init.gradle.kts uiTestCoverageReport -PenvironmentName=263
```

The report is in `build/reports/coverage/263/ui-tests/`. To set it against the static dead-code report, see
[Against the plugin at work](DeadCodeAnalysis.md#against-the-plugin-at-work). Delete the `.exec` files of failed runs
first if the report should show only complete scenarios.

## How it works

- [`UiTestIde`](../intellij-plugin/testUi/org/hyperskill/academy/uitest/UiTestIde.kt) prepares the IDE:
  - it replaces Starter's installer: the IDE that the IntelliJ Platform Gradle Plugin extracts is a multi-OS
    distribution, without `bin/idea64.exe` and without a JBR, which Starter's own launcher needs. `ExtractedIde` starts
    it the way `product-info.json` describes: `java @args-file` with the main class, class path and JVM options;
  - it empties the config and plugins directories, which Starter keeps between runs, and installs the built plugin;
  - it writes the mock server's address to `options/other.xml` (`Hyperskill URL`) and a logged-in account to
    `options/hyperskill.xml`;
  - it turns off the non-modal welcome screen (see [Pitfalls](#pitfalls)) and adds the JaCoCo agent when asked.
- [`HyperskillMockServer`](../intellij-plugin/testUi/org/hyperskill/academy/uitest/HyperskillMockServer.kt) serves
  recorded projects from [`testUiResources/hyperskill`](../intellij-plugin/testUiResources/hyperskill), keeps the
  attempts and submissions the IDE posts, and decides the stages the server checks with the test's `remoteCheck`.
  A request it doesn't know fails the test: the plugin started using an API the tests don't cover.
- [`HyperskillStageTest`](../intellij-plugin/testUi/org/hyperskill/academy/uitest/HyperskillStageTest.kt) opens a
  stage the way the website does, with a request to the IDE's built-in server and the Hyperskill site as `Origin`.
  It presses Start in the course dialog, waits for the background tasks, and presses Check and Next in the task's
  window. It knows the verdict from the submissions that reach the mock server.

To record a project, or to update one after it changed on hyperskill.org:

```shell
python scripts/ui-tests/record_hyperskill_fixtures.py 113 220
```

It fetches the public data anonymously and resets the values that describe the requesting user.

### Adding a scenario

1. Record the project, then add a `StageScenario`: the file to edit, the solution and, for a stage the server checks,
   what the mock server should take as correct.
2. Add the plugins the language needs to `requiredPlugins`, if the free mode of IntelliJ IDEA lacks them.
3. Run it once and read `<test>-requests.txt`: a request the mock server doesn't know needs a handler.

## Pitfalls

Each of these broke a run of the pilot; the code has a comment where it handles them.

- **Starter's environment of the IDE is exactly the map the installed IDE returns.** Every other variable is removed,
  `PATH` included. Without it, the IDE finds no Node.js (`No executable found in %PATH%`). On Windows the map has to
  be case-insensitive, or `Path` doesn't match `PATH`.
- **A new config of IntelliJ IDEA 2026.3 starts in free mode.** The Ultimate module is off, and with it Node.js and
  the plugin's `hs-JavaScript`. In the pilot's runs, the license this machine has didn't turn it on before the
  project was opened from the website. The stage tests turn the module on through the plugin manager, as the IDE does
  after activation; `javascript stage in free mode` leaves it off. It doesn't check a license: to run the IDE as a learner's licensed IDE, give it one with
  `IDETestContext.setLicense`.
- **Driver's `enableUltimateModule` doesn't work on 2026.3.** It calls `DynamicPlugins.loadPlugins` with two
  parameters, which has three now, and it doesn't clear the disabled mark. `PluginEnabler.getInstance().enable` does
  both.
- **Driver's `click` moves the real mouse.** When another window covers the IDE, the click lands on that window, and
  the IDE logs `Click was unsuccessful`. The tests press buttons with `doClick` on the EDT.
- **Background tasks come in waves**: the JDK, then the Gradle import that waits for it, then indexing. A single
  `waitForIndicators` returns in the gap between them. The test waits until nothing has run for 20 seconds.
- **The Gradle tool window opens with the first import** of a project that isn't marked as new, and hides the task's
  window, which holds Check. `EduGradleUtils.setGradleSettings` marks a course project, and `openCourse` fails if the
  task's window isn't there after the import.
- **Closing the project from the test** through `ProjectUtil` fails on the EDT. `reopenProject` of the performance
  plugin, called through Starter's `execute`, closes and opens it as a person does.
- **The embedded browser is drawn a moment later** than Swing. A picture taken right after a step may still show the
  page of the previous one, so wait for the text of the page first (`askPage`).
- **The non-modal welcome screen is a project of its own**, and a test IDE asks whether to trust it. While that
  dialog is open, the plugin refuses requests from the website. The test IDE starts with the classic welcome screen.
- **Application `PropertiesComponent` values are in `other.xml`**, component `PropertyService`, as JSON in `CDATA`.
- **DataGrip has no welcome screen.** While it starts, it opens a project of its own, `default`, sometimes only after
  the request from the website, and the course opens in a second window. The test finds the course's project by its
  `course-info.yaml`, not as the only open project.
- **DataGrip's Project View takes only panes of its own kinds** (`DataGripProjectView.addProjectPane` keeps
  `ProjectViewPane` and `ScopeViewPane`), so `CourseViewPane` is never there. `DataGripCourseViewPane`, a
  `ProjectViewPane`, shows the course in DataGrip instead; the test expects it there.
- **The built-in server listens on 11111**, outside 63342..63362. The plugin's OAuth code warns about it; that's
  harmless here.
- **`gradlew.bat --tests *java*` runs no test from the checkout.** On Windows `java.exe` replaces an argument with a
  wildcard by the files it matches in the current directory, quoted or not, and the checkout has `.java-version`. The
  build still succeeds, as `failOnNoMatchingTests` is off. Run Gradle from another directory with `-p <checkout>`,
  as the `ui-tests` skill does, or use a pattern no file there matches, such as `*java stage*`.
