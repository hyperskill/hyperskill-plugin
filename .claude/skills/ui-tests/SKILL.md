---
name: ui-tests
description: Run the UI tests of the Hyperskill Academy plugin in a real IntelliJ IDEA (IDE Starter) or of the VS Code extension in a real VS Code (Playwright), follow them step by step while they run, and read what happened - which step a test reached, why it failed, the IDE's log, its component tree, pictures of its windows and every request to the mock Hyperskill server. Use to see a change work the way a learner meets it - opening a project from the website, Check, Next - before calling it done, when a UI test fails, or when a task asks to verify the plugin in the IDE.
---

# UI tests: run, follow, read the result

The tests open a Hyperskill project the way the website does, press Check on a wrong and then a right solution and
go to the next stage, against a local mock of Hyperskill. What each one covers and how it works:
`documentation/UiTests.md` (IntelliJ) and "UI tests" in `CONTRIBUTING.md` of hyperskill-plugin-vscode.

Everything goes through `.claude/skills/ui-tests/scripts/ui_tests.py` (Python 3, standard library; `python` on
Windows, `python3` elsewhere; `--help` prints the options).

## Before a run

- **The screen.** The IDE's or VS Code's window comes to the front for the whole run. Tell the person before the
  first run in a conversation that windows will appear for a few minutes.
- **One run per client at a time.** A second `run` of the same client exits with code 3 and names the run going
  on: follow that one or wait. An IntelliJ run also refuses while ports 11111/7777 are taken (another test IDE) or
  another Gradle build runs in the same checkout.
- **Your own checkout.** Run IntelliJ tests from a worktree of your own, not from a checkout other sessions build
  in. In a worktree the script shares the main checkout's extracted IDEs; the first build there still takes about
  ten minutes, of which about four are silent.
- **IntelliJ:** platform 263 (the tests are written against Starter of 2026.3), Node.js on `PATH` for the JavaScript
  tests, the network for the Java test (Gradle, hs-test, the JDK). **VS Code:** `--repo`, a checkout of
  hyperskill-plugin-vscode that has `test/ui`; `node` and `npx` on `PATH`.

## Run and follow

1. Start the run with Bash, `run_in_background: true`:

   ```bash
   python .claude/skills/ui-tests/scripts/ui_tests.py run intellij                 # all five tests, ~3.5 min after the build
   python .claude/skills/ui-tests/scripts/ui_tests.py run intellij --tests "*java*"
   python .claude/skills/ui-tests/scripts/ui_tests.py run vscode --repo <hyperskill-plugin-vscode checkout>
   ```

   The first line it prints is the run's directory, in `<temp>/uit/`.
2. Follow it with Monitor (`timeout_ms: 1800000`). Each line is an event: the phase (build, tests), a test that
   started, each step of the learner, a picture of the windows, a test's verdict with its last step and error. With
   no event for three minutes it prints where the run is and for how long:

   ```bash
   python .claude/skills/ui-tests/scripts/ui_tests.py watch --client intellij
   ```

   `watch` only reads the run's files: when Monitor expires, start it again, the run goes on. It ends with the
   run's last line.
3. When the background `run` exits, read `<run>/result.json`. Exit codes: 0 passed, 1 a test failed, 2 the build or
   the setup failed (`build_errors`), 3 busy, 4 stopped.

`status --client intellij` prints where a run is now. **To stop a run, use `stop --client intellij`**, never TaskStop
on the background `run`: on Windows that kills the shell only, and Gradle and the test IDE go on.

## Reading the result

`result.json` has `state` (`passed`, `failed`, `build-failed`, `busy`, `stopped`) and, for every test, `status`
(`passed`, `failed`, `skipped`, `not finished` when stopped), `duration_s`, `steps` (what the learner did, in order),
`error` and `artifacts`. For a failed test:

1. **The last step** says where the scenario stopped: opening the project, the course dialog, background tasks,
   Check, Next. The `error` is the root cause of what the test saw there and `where` the test's line (IntelliJ);
   `stack` has the rest.
2. **`requests`**: every request the IDE sent to the mock server, in order. A missing submission means Check never
   reached the server; a request the mock doesn't know fails the test by itself.
3. **`idea_log`** (IntelliJ) or **`Hyperskill.log`** (VS Code): search for `Plugin to blame`, `ERROR`, the plugin's
   package `org.hyperskill.academy`. The `triage-user-log` parser reads an `idea.log` too.
4. **`ui_hierarchy`** (IntelliJ, written when a test fails): the IDE's Swing component tree as HTML, with the text of
   every label and button. Search it for the dialog or message that was on the screen.
5. **`window_pictures`**: pictures of the IDE's or VS Code's windows only, taken after each step (the blank ones of
   hidden windows are left out). Look at them with Read. In the IDE that Gradle extracts for 2026.2 and 2026.3 the
   task description is empty, as JCEF is missing there: that is not a failure. **`desktop_screenshots`** are
   Starter's captures of the whole screen, taken before the IDE closes and when a test fails: they show whatever
   else was on the person's screen, so don't open, attach or send them.

The IntelliJ artifacts are in the run's `w` directory, up to 2 GB a run with the test IDEs' own directories: a new run
removes it from all but the two latest runs. Every run keeps `events.jsonl`, `output.log` and `result.json`.

A failure is about the plugin only when the evidence points at it: a missing JDK, the network for Gradle or a busy
port fail the same tests. Say which it is, with the step and the lines that show it.

## Writing steps into tests

Progress comes from the tests themselves. In `HyperskillStageTest` a line `[ui-step] <what the learner does>` is a
step, `[ui-picture] <name>` a picture of the windows (`picture(name)`), `[ui-test] <testName>` names the test's
directories. In the VS Code tests every `test.step` is a step and every attached PNG a picture. Add a step before
anything that can wait long, so `watch` says what a run waits for.
