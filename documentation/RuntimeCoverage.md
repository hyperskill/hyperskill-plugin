# Runtime coverage: which plugin code actually runs

Unit tests say what the tests touch. To find out what a learner's work in the IDE touches, run the sandbox IDE
with the [JaCoCo](https://www.jacoco.org/jacoco/) agent, go through the scenarios below, and build a coverage report.
Code that never ran is a candidate for removal, not proof: see [Reading the report](#reading-the-report).

Everything is opt-in. It works only when [`scripts/coverage.init.gradle.kts`](../scripts/coverage.init.gradle.kts)
is passed to Gradle with `-I`; regular builds don't change.

## Collecting

```shell
./gradlew -I scripts/coverage.init.gradle.kts :intellij-plugin:runIdea
```

- **Exit the IDE with File | Exit.** The agent writes its data when the JVM shuts down: if the IDE is killed or
  the Gradle run is stopped, the session is lost.
- Each IDE session writes its own file to `build/coverage/<environmentName>/runtime/`, and the report merges
  all of them. Collect in as many sessions and IDEs as needed.
- Language modules load only in an IDE that has the language plugin, so one IDE is not enough:

  | Task                | IDE                                    | Covers                                                    |
  |---------------------|----------------------------------------|-----------------------------------------------------------|
  | `runIdea`           | IntelliJ IDEA Ultimate + plugins       | Java, Kotlin, Python, JavaScript, Go, Scala, Shell, SQL, PHP, Rust |
  | `runCLion`          | CLion, classic engine                  | C++ (`hs-Cpp`, `CLion-Classic`)                           |
  | `runCLion-Nova`     | CLion Nova                             | C++ (`CLion-Nova`)                                        |
  | `runRider`          | Rider                                  | C# / Unity (`hs-CSharp`)                                  |
  | `runPyCharm`        | PyCharm                                | Python in PyCharm (only if PyCharm-specific paths matter) |

- Use one `environmentName` for the whole collection, and don't rebuild with another one in between: the report
  needs the class files that ran. The script copies them to `build/coverage/<environmentName>/classes/` when an
  IDE session starts, so a rebuild with the same sources is harmless.
- To start over (for example after changing code), delete `build/coverage/<environmentName>/`.

Coverage of the tests can be collected the same way, by passing the script to any test task:

```shell
./gradlew -I scripts/coverage.init.gradle.kts :intellij-plugin:test
./gradlew -I scripts/coverage.init.gradle.kts testCoverageReport
```

## Walkthrough

Go through what a learner does, including what goes wrong. Each item names the code it is meant to reach.
Mark items that don't apply (for example, no Hyperskill track in that language) instead of skipping them silently:
the report can't tell "not used" from "not tried".

### Start, login, settings

- [ ] Start the IDE with no project open: welcome screen, Hyperskill tab (`welcomeScreen`, `newproject.ui`)
- [ ] Settings | Tools | Hyperskill Academy: log in through the browser, log out, log in again (`EduConfigurable`, `authUtils`, OAuth REST service)
- [ ] Status bar widget: open it, log out and in from it (`widget.hyperskill`)
- [ ] File | Hyperskill Academy | Browse Courses: not logged in, then logged in; pick a project and open it (`BrowseCoursesAction`, `newProjectUI`)

### Opening a course

- [ ] "Open in IDE" for a project stage on hyperskill.org, with no project open (`HyperskillOpenProjectStageRequest`)
- [ ] The same while that project is already open, and while another project is open
- [ ] "Solve in IDE" for a topic problem (`HyperskillOpenStepRequest`), in the project's language and in another one (language dialog)
- [ ] Reopen a course from My Courses on the welcome screen; remove one from the list
- [ ] Restart the IDE with a course project open (project activities, YAML and learning-objects storage loading)

### Every language track

For each language Hyperskill has a track in: Java, Kotlin, Python, JavaScript, Go, Scala, Shell, C++ (CLion classic
and Nova), C# (Rider). PHP, Rust and SQL have plugin modules but no entry in `HyperskillLanguages`: if no track uses
them, write that down.

- [ ] Create the project; let it set up the SDK (JDK download, Python interpreter / virtual env, Node.js, Go SDK, toolchain)
- [ ] Run the task's code (Run action, run configuration)
- [ ] Check a stage with failing tests, then with passing tests
- [ ] Check a code problem: compilation error, wrong answer, right answer

### Task types

- [ ] Theory step: read it, continue to the next step
- [ ] Code problem (`CodeTask`): wrong, right, Retry
- [ ] Stage with local tests (`EduTask`): fail, pass, open Check Details
- [ ] Remotely tested stage (`RemoteEduTask`)
- [ ] Quizzes: every kind available (choice, string, number, matching, sorting, table, fill-blanks, parsons, math, free answer, …): wrong, right, Retry
- [ ] A step the IDE can't solve (video, dataset, admin, prompt, …): it should offer to open it on the site (`UnsupportedTask`)
- [ ] Compare with Answer and Apply Code from the diff, Open on Site, Leave Feedback, Reset Content

### Framework project (stages share one directory)

- [ ] Solve a stage and go to the next one: changes carried over
- [ ] Go back to a previous stage and forward again
- [ ] Change code in an earlier stage, then go forward: merge / conflict dialog
- [ ] Restart the IDE in the middle of a project, then keep navigating (framework storage)
- [ ] Open a project created by an older plugin version, if you have one (legacy storage migration)

### Task window and navigation

- [ ] Next / Previous buttons and the navigation map
- [ ] Topics tab: open a topic, solve a problem from it
- [ ] Submissions tab: list, open a submission, apply it
- [ ] Links in a description: to another step, to code in the project, to the web
- [ ] Switch the task description panel; hide solved lessons
- [ ] Project view: try to rename and move a task or lesson (should be refused); create, rename and delete your own file in a task

### Updates

- [ ] Update the course from the editor notification or the action
- [ ] Sync the course with the server

### When things go wrong

- [ ] Without network: open a course, check a task, load submissions
- [ ] Log out with a course open, then check a task
- [ ] Collect Diagnostic Data
- [ ] After finishing a project: post it to GitHub; the suggestion to share the result

Finish with **File | Exit**.

## Building the report

```shell
./gradlew -I scripts/coverage.init.gradle.kts coverageReport
```

- HTML: `build/reports/coverage/<environmentName>/runtime/index.html`, by package, class, method and line.
  `coverage.xml` and `coverage.csv` next to it are for scripts.
- In IntelliJ IDEA: **Run | Show Coverage Data…**, add the `.exec` files from `build/coverage/<environmentName>/runtime/`,
  pick JaCoCo as the runner. Lines are colored right in the editor.

## Reading the report

Not having run proves little on its own: error handling, migrations of old projects, other operating systems and other
IDEs don't run in one walkthrough. Decide per class or function with the static picture too
(the "Unused declaration" inspection, with the Plugin DevKit plugin so that `plugin.xml` registrations count as usages):

| Ran in the walkthrough | Reachable in code | Decision                                                        |
|------------------------|-------------------|-----------------------------------------------------------------|
| yes                    | —                 | keep                                                            |
| no                     | yes               | review: usually error paths, other IDEs/OS, migrations          |
| no                     | no                | remove                                                          |

Not measured:

- copies of platform classes kept in `branches/*/src/com/...` (only `org.hyperskill.academy.*` is instrumented);
- `buildSrc` and the Gradle build itself.
