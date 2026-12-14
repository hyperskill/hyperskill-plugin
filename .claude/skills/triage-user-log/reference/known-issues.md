# Known issues and their log signatures

Each `##` id below is the one `parse_idea_log.py` prints under "Known issues". "Fixed in" is the first
Marketplace release that ships the fix. Check it with `scripts/release_ref.py --contains <commit>`: an
entry written before a release still says "not released" until someone updates it. Compare that version
with the user's plugin version from the Sessions table.

When a report matches none of these and you find the cause, add an entry (id, signature, symptom, cause,
fix, workaround) and add the signature to `KNOWN_ISSUES` in the parser.

## lost-topics

- **Signature:** repeated `Skipping save of section 'Topics': its children were not fully resolved during load`.
- **Symptom:** topics the student opened vanish from the course tree after the IDE restarts. Their files
  stay on disk. Opening the topic again from the browser creates a `<topic> (1)` folder.
- **Cause:** one topic listed in `Topics/section-info.yaml` has no folder on disk. The partial-load guard
  then skipped every later save of `Topics`, so new topics never reached `content:`. It often starts with
  `theory-step-title` below, which created a stray topic that the student later deleted.
- **Fix:** #75 (`472eaf4db`, keeps unresolved names in `content:`). Not released as of 2026.22; it ships in 2026.23.
  The fix does not bring back topics that were already dropped.
- **Workaround:** close the IDE. Make `content:` in `Topics/section-info.yaml` list exactly the `Topics`
  subfolders that contain a `lesson-info.yaml`. Reopen the IDE.
- Red herrings: OneDrive, `vfs.windows.use.buffered.directory.stream`.

## theory-step-title

- **Signature:** WARN `Can't get theory step title for <id> step` from `HyperskillOpenInIdeRequestHandler`.
- **Symptom:** "Open in IDE" from the website creates a topic folder named after the problem instead of the topic.
- **Cause:** none of the topic's recommended steps (plus the requested one) was a theory (`text`) step, so
  the plugin fell back to the problem's title. This is still how main behaves; it is not an error by itself.
  It matters because the student often deletes that folder later, which led to `lost-topics` up to 2026.22.

## settings-reset-on-focus

- **Signature:** `WARN SettingsEditor - resetUnmodifiedOnWindowFocus: resetting <page>`.
- **Symptom:** the user logs in from Settings, the browser login succeeds, and the Settings page shows
  them logged out again. More generally, settings revert on their own on 2026.2+.
- **Cause:** since 2026.2 the non-modal Settings window calls `reset()` on a page that became modified while
  the window was unfocused. Finishing OAuth in the browser made `LoginOptions` modified.
- **Fix:** #70 (`ffe642e87`), **2026.22**.
- **Workaround:** log in from the course or tool window instead of Settings, or update.

## java-debugger-module

- **Signature:** `ClassNotFoundException: com.intellij.debugger...` or `com.intellij.execution...` with
  `ContentModuleDescriptor(id=ai-debugger-jvm`, usually inside `Cannot create extension (class=...JvmAIDebuggerBreakpointType)`.
- **Symptom:** a startup error balloon blaming the plugin. The AI debugger does nothing for Java/Kotlin tasks.
- **Cause:** on 2026.1+ the Java plugin's debugger and execution classes live in separate modules. The
  `ai-debugger-jvm` content module did not declare them (EDU-9198).
- **Fix:** #64 (`9627aa2ba`), **2026.22**.

## ai-debugger-click

- **Signature:** `Can't find test text for ...` (a course in any language but Java or Kotlin) or
  `An error occurred in the ai debugging session` (Java or Kotlin, or the service did not answer), thrown from
  `org.hyperskill.academy.ai.debugger` classes.
- **Symptom:** an IDE error right after the learner clicked "Start debugging session" in the banner that a failed
  local check shows ("Debugging may help to resolve the problem...").
- **Cause:** the AI debugger showed its banner after every failed local check, in every language, but only Kotlin
  had the whole chain. For Java and Kotlin the click sent the stage files, tests, description and code to
  `edu-ai-debugger-service.labs.jb.gg`. Every check also appended to `<config>/plugins/ai-debugging/aiDebugging.log`.
- **Fix:** the AI debugger was removed (branch `feature/remove-ai-debugger`). Not released as of 2026.22.
- **Workaround:** ignore the banner; the check result itself is correct.

## go-impl-module

- **Signature:** `ClassNotFoundException: com.goide...` with a `hs-Go` or `Hyperskill Academy` class loader, on 2026.3+.
- **Symptom:** Go courses don't open or have no Go SDK. Browse Courses may fail.
- **Cause:** on 2026.3 the Go plugin moved its implementation to `intellij.go.impl`. hs-Go has to declare it (EDU-9241).
- **Fix:** #78 (`ae375a9c9`). Not released as of 2026.22.

## learn-ide-module

- **Signature:** `ClassNotFoundException: com.intellij.openapi.wm.impl.welcomeScreen.learnIde...` on 2027.1.
- **Symptom:** Browse Courses / the Learn tab fails on 2027.1 EAP builds.
- **Cause:** 2027.1 moved `CourseInfo` into its own module. hs-core no longer uses it.
- **Fix:** #78 (`ae375a9c9`). Not released as of 2026.22, and no release supports 2027.1 yet.

## python-eel-api

- **Signature:** `NullPointerException ... "eelApi" is null` from `SystemPythonService` / `findSystemPythons`.
- **Symptom:** on PyCharm/IDEA 2026.3 the course offers only "install Python 3.14.x" even though Python is
  installed. Windows can still list interpreters from `%LOCALAPPDATA%\Python`, so it is mostly a macOS and Linux report.
- **Cause:** 2026.3 GA removed the default value of `eelApi`, and the plugin called the method reflectively (ALT-11110).
- **Fix:** #77 (`f5190d406`). Not released as of 2026.22.
- **Workaround:** pick the interpreter by hand in the course creation dialog, or create the course venv yourself.

## python-no-interpreters

- **Signature:** `findSystemPythonPaths: SystemPythonService is not available` or `SystemPythonService found 0 interpreters`.
- **Symptom:** no interpreter detected.
- **Meaning:** either the case above, or Python really isn't on the machine. The built-in installer only
  works on Windows and macOS, installs one patch per minor version, and ignores `.python-version`.

## python-sdk-additional-data

- **Signature:** `doesn't have an additional data: it was created by buggy code`.
- **Symptom:** the user browsed to an interpreter by hand and the project opened with "No interpreter".
- **Cause:** the SDK was created without `PythonSdkAdditionalData`. `PythonSdkUpdater` rejects such SDKs since 2026.2.
- **Fix:** #77 (`f5190d406`). Not released as of 2026.22.
- **Workaround:** remove that interpreter in Settings > Python Interpreter and add it again from that page.

## edt-in-write-action

- **Signature:** `Access is allowed from Event Dispatch Thread (EDT) only` with a plugin frame and a
  `DefaultDispatcher-worker` thread.
- **Cause:** on 2026.2+ a suspending `writeAction {}` runs on a background thread. A platform call inside it
  that needs the EDT throws. Use `edtWriteAction {}`.
- **Fix:** case by case: find the plugin frame and check whether main still calls `writeAction` there.

## jdk-corrupt

- **Signature:** `sdk.java.corrupt.error` or `The selected directory is not a valid home for JDK`.
- **Symptom:** a JVM course opens with "No SDK configured" or `<No SDK>` in Project Structure.
- **Meaning:** the downloaded or detected JDK home was rejected while it was being added. Read the
  `--around` window for the JDK download and the SDK name. `<No SDK>` means no JDK name was stored at all.
  `<name> [Invalid]` means a name was stored but it isn't registered.

## plugin-not-loaded

- **Signature:** `plugin 'Hyperskill Academy' ... requires / is incompatible / not installed`, or the same for
  `JetBrains Academy`. The Sessions table shows **not loaded**.
- **Meaning:** the IDE build is outside the plugin's `since`/`until` range, a required bundled plugin is
  disabled, or the old JetBrains Academy plugin is installed next to Hyperskill Academy. Only one of them can
  own the shared extension points, so ask the user to disable JetBrains Academy.

## Patterns without a fixed signature

- **Freeze on Check/Run/Next (2026.2):** a `threadDumps-freeze-*` dump where the EDT is in
  `ActionManager.tryToExecute` → `runUpdateSessionForInputEvent`, and a background read action waits on a
  pending write action. Permanent; only killing the IDE helps. Fixed by #62 (`8751857d1`), **2026.21**.
- **Wrong node names in the course tree** (`src [main]` instead of the task name): something threw inside
  `EduNode.updateImpl`. Look for an exception from a course view class at the same time. Fixed by #60
  (`df73d2c21`), **2026.21**. Any new exception there has the same symptom.
- **Two Gradle modules per task, or every module reported as removed after an update to 2026.2:** phased
  Gradle sync renames modules whose names have dots or spaces. It happens once and is harmless.

## Where users find their logs

- In the IDE: **Help | Collect Logs and Diagnostic Data** makes one zip with every log, freeze dumps and
  system info. It is the best input. **Help | Show Log in Explorer/Finder** opens the folder.
- Folder: Windows `%LOCALAPPDATA%\JetBrains\<Product><version>\log`, macOS `~/Library/Logs/JetBrains/<Product><version>`,
  Linux `~/.cache/JetBrains/<Product><version>/log`. `idea.log` is the newest file; `idea.1.log` and later are older.
- For more detail next time: **Help | Diagnostic Tools | Debug Log Settings**, add `#org.hyperskill.academy`,
  reproduce the problem, then collect the logs again.
