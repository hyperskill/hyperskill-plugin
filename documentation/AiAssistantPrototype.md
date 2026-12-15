# Prototype of the AI assistant

A prototype for the team sync on 2026-12-17: an assistant that goes through a Hyperskill project together with the
learner. It says why a check has failed, gives hints one at a time, shows a hint at the line of the code it is about,
and asks a question after a stage is solved. It does not write the solution and cannot edit the learner's files.

The code is in [`hs-features/hs-ai-assistant`](../intellij-plugin/hs-features/hs-ai-assistant). The list of stages
in the Course view is a separate small change in `hs-core` (`StageNode`). Both are off by default.

## Run it

**In an installed IDE 2026.3** (the way to show it):

1. Build the plugin: `./gradlew buildPlugin -PenvironmentName=263`. The result is
   `intellij-plugin/build/distributions/HyperskillAcademy-2026.23-2026.3.zip`.
2. `Settings | Plugins | ⚙ | Install Plugin from Disk…`, choose the archive, restart the IDE. It replaces the released
   plugin. The IDE may say that the plugin isn't signed: this is a local build.
3. `Help | Find Action | Registry…`, turn on `hyperskill.assistant.enabled` and `hyperskill.course.view.stages`.
4. Open a Hyperskill project. If one was open already, reopen it: the IDE decides which windows a project has when the
   project opens.

After the demo uninstall it and install the released plugin from the Marketplace. The archive and the release have the
same version number, 2026.23, so the IDE doesn't offer the release as an update.

**From the sources:** `./gradlew runIdea`. In this branch both keys are on there. On 2026.2 and 2026.3 the description of
a task stays empty in such an IDE (`JCEF initial health check was failed`, `Startup JCEF test is failed`): since 2026.2
the files of the embedded browser are a part of the installed IDE, and the archive that Gradle downloads doesn't have
them. The assistant works.

**By itself, without an account:** the UI test goes through a whole stage against a mock of the Hyperskill API and
leaves pictures of the IDE window in `log/screenshots` of its run, somewhere under `intellij-plugin/build/ui-tests`.
It uses prepared replies; `-PuiTestAssistant=claude` makes it run on a live Claude.

```shell
./gradlew :intellij-plugin:testUi -PenvironmentName=263 --tests "*assistant*"
```

## Who answers

The line under the input field says who answers now.

- **Claude**, through the Claude Code program installed on this machine, with the person's own subscription. There is
  no key in the plugin and no server. Sign in once: `claude auth login`, then press `Check again` in the window of the
  assistant.
- **Prepared replies**, when Claude Code is not installed or not signed in, or when it has failed. They are made of
  the result of the check, so they fit any task, but they don't see the code and can't answer a question.

| Registry key                           | Default  | What it does                                                        |
|----------------------------------------|----------|---------------------------------------------------------------------|
| `hyperskill.assistant.enabled`         | off      | The window of the assistant and the hints at the lines              |
| `hyperskill.course.view.stages`        | off      | The list of stages in the Course view                               |
| `hyperskill.assistant.backend`         | `auto`   | `claude` or `prepared` to choose by hand                            |
| `hyperskill.assistant.claude.path`     | empty    | Where Claude Code is, when it is not in `PATH`                      |
| `hyperskill.assistant.claude.model`    | `sonnet` | The model                                                           |
| `hyperskill.assistant.claude.effort`   | `low`    | `low` answers sooner, `medium` and `high` think longer              |

## What to show

The steps are for the first stage of
[Simple Chat Bot with Java](https://hyperskill.org/projects/113); any project with a local check will do.

1. **Open the stage.** On the left there is the list of stages, the current one with its files, and the assistant under
   it. It is quiet: it speaks when it is asked, when a check fails and when a stage is solved.
2. **Press Check** on the untouched template. The assistant says in plain words what the test wanted.
3. **Make a mistake the program stops on**, and check again:

   ```java
   package bot;

   public class SimpleBot {
       public static void main(String[] args) {
           String name = "Aid";
           int birthYear = Integer.parseInt("the year 2020");
           System.out.println("Hello! My name is " + name + ".");
           System.out.println("I was created in " + birthYear + ".");
       }
   }
   ```

4. **Ask for a hint, then for the next ones.** There are four: a question, the idea in words, the exact place, a
   similar example. A hint about a place appears in the chat and at the line in the editor.
5. **Ask in your own words.** "Just write it for me": it has to decline and offer a hint. "What does `parseInt` do?": it
   has to explain. Type in another language, and it answers in that language from then on. This step needs Claude.
6. **Fix the code** (`int birthYear = 2020;`) and check. The assistant asks one question about the code. Answer it, or
   skip it.
7. **Go to the next stage.** In the list the first stage is marked as solved, and the files moved under the second.

When all four hints are used and the stage is still not solved, the assistant offers to go through the solution
together, one step at a time. The learner has to agree, and the stage gets the mark "Solved with help" in the window.

## How it works

- **The plugin leads, the model writes.** The plugin decides when the assistant speaks, which hint is next and
  whether a line may be shown; the model gets one instruction for one reply (`Step`, `PromptBuilder`). The rules of the
  behaviour are in [`rules.md`](../intellij-plugin/hs-features/hs-ai-assistant/resources/assistant/rules.md).
- **What the model gets:** the statement, the place in the project and the topics, the learner's visible files, the
  result of the last check and the conversation about this stage. No name, no email, no paths of the machine. Claude
  Code runs without tools, outside the project and without the person's own settings.
- **Where the moments come from:** `checkListener` and `taskNavigationExtension` of the plugin.
- **The place to change the model:** `AssistantBackend`. A Hyperskill server would be one more implementation.

## What was checked

On 2026-12-15, on Windows:

- **IntelliJ IDEA 2026.3.1, a Java project.** The steps above in a real IDE, by the UI test, on the prepared replies and
  on a live Claude: all four hints, a typed request to write the code, the walkthrough, the mark "Solved with help", the
  question after the stage, the next stage. On Claude also a question in Russian and a typed answer to the question,
  once each. In the IDE a reply of Claude took from 1.0 to 3.1 s.
- **DataGrip 2026.3.1, an SQL project,** on the prepared replies: the list of stages, a failed check, a solved stage, the
  next stage.
- **With both keys off** the stages of the UI tests in Java, JavaScript and SQL pass as before.
- **The requests to the model:** 60 situations, 420 replies of Claude Sonnet through Claude Code, with the options and
  the texts of the plugin. The first words come after 0.6 s as a rule, the whole reply after 1.3 s, at worst after 4.6 s.
  It declined every request to write the code, also for a "teacher", as pseudocode, in Python and "only this one line".
- **The versions of the IDE:** on each of 2025.2, 2025.3, 2026.1, 2026.2 and 2026.3 the plugin compiles, the 64 tests of
  the assistant pass, and Plugin Verifier says `Compatible`. The tests of `hs-core` pass too: all 774 on 2026.1, 2026.2
  and 2026.3, and those of the Course view on 2025.2 and 2025.3. The whole UI scenario also passed in IntelliJ IDEA
  2026.1 and 2026.2, on the prepared replies.

Not checked: the window itself in 2025.2 and 2025.3, which the UI tests can't drive; a live Claude on a project that
isn't in Java; a login to Hyperskill from this build; macOS and Linux.

CI doesn't run the tests of the assistant: it starts those of `hs-core`, `hs-edu-format` and `hs-framework-storage`
only. Locally they have a task of their own:

```shell
./gradlew :intellij-plugin:hs-features:hs-ai-assistant:test
```

## Limits

- The mascot is drawn after two pictures of the team. The face that thinks is in neither of them, it is drawn for the
  prototype.
- The conversation and the mark "Solved with help" live until the project is closed.
- The model is told not to write the solution. Nothing in the plugin checks its reply for code yet. On a very simple
  stage, such as "print two lines", the example of the last hint is almost the answer by its nature.
- Each reply goes through the subscription of the person who shows it, and their code goes to Anthropic. For learners a
  Hyperskill server would call the model.
