# AI assistant for learners

**Status:** working notes of a discussion, started on 2026-12-14 and updated as it goes. Nothing is agreed with the
team. A prototype of the behaviour on a task was built on 2026-12-15, on the branch `spike/ai-assistant`. On 2026-12-23
the owner decided that the next release has it on for everyone; it is not released yet. Each section is marked:
**agreed** (the plugin owner said yes), **proposed** (written down, not discussed yet) or **open**.

Related documents:

- [Plugin entry and catalog](PluginEntryAndCatalog.md): what a new person sees in the plugin before any assistant.

## Why

The plugin owner's view, 2026-12-14:

- People could always learn from YouTube or from paid courses. Now they can also ask an AI, and AI is a part of the
  job itself.
- Hyperskill has a large catalog of tasks, as courses and projects, where a person can learn to code. Offered as it
  is, it no longer attracts people: it looks like the old way of learning.
- The way forward: bring AI into the learning process and teach people to code together with AI. The result must not
  be people who are helpless without AI. It must be people who understand what is going on and can work things out.

One clarification (proposed, no objection so far). Tasks with an automatic check and projects are not what got old.
What got old is that the learner is alone with the task: they are stuck, the test fails, and there is nobody to ask.
Then they go to a general chat and get a finished solution instead of knowledge.

## What the assistant does

**Agreed** on 2026-12-14: the owner said that the list is close to what they had in mind.

1. **Leads through the program.** Says what comes next and why.
2. **Helps to solve.** When the learner is stuck, it asks a leading question. Each next hint is more specific, but it
   does not write the solution.
3. **Explains errors.** When a test fails, it shows where to look and what to check, and does not fix the code.
4. **Checks understanding.** After a solved task it asks one question, such as "why is it done this way here?".
5. **Swaps the roles at later stages.** The AI writes the code, the learner finds the mistake in it and explains it.
   This is what working with AI looks like for a programmer.

Points 1 to 3 are the owner's. Points 4 and 5 were added so that the result is people who understand: help comes in
doses, and understanding is checked.

## Why not just a general chat

**Proposed.**

A chat answers the question it was asked. A beginner does not know what to ask or in what order, and cannot tell
whether they have learned the thing. Hyperskill has a program and an automatic check, so an assistant built on them
knows where the learner is now and what they can already do. A chat without a course does not know that, and by
default it hands over the solution.

## Behaviour on a task

**Draft, under discussion.** The principle, the three moments and the hint ladder were shown to the owner on
2026-12-14 and met no objection. The walkthrough with a mark was chosen by the owner the same day. The rest is
proposed.

### The principle

The learner writes the code. The assistant holds back one thing only, the solution of the task, and explains
everything else directly.

1. It never writes the solution of the task or a missing part of it, and it does not edit the learner's files.
2. Everything that is not the point of the task it explains directly: theory, the task statement, a compiler message,
   the IDE, the environment.
3. The check is the judge. The task is solved when the check passes. The assistant does not say that the code is
   correct; it says what it sees.
4. Short, and one thing at a time: a few sentences, one question in a message, in the learner's language.
5. What it says is tied to the task statement, the learner's code or the result of the check. When it is not sure, it
   says so.

### When it speaks

It is quiet by default and says nothing while the learner is typing. It speaks at three moments:

- **The learner asks.**
- **The check fails.** It says in plain words what failed, which is not a hint yet, and offers a hint.
- **The task is solved.** One question, then what comes next.

### When the learner asks for help

First it finds out what kind of help is needed, with three ready answers to pick from:

| The learner picks                | What the assistant does                                                            |
|----------------------------------|------------------------------------------------------------------------------------|
| "I don't understand the task"    | Explains the statement in other words, with an example of input and output         |
| "I don't know where to start"    | Asks for the learner's plan in two or three sentences and reacts to the plan; with |
|                                  | no plan, the hint ladder                                                           |
| "My code doesn't work"           | The same as after a failed check                                                   |

### The hint ladder

The learner asks for each next step, and the assistant does not skip steps.

1. **A leading question:** where to look.
2. **The idea in words:** the concept or the approach, with a link to the topic in the program.
3. **The exact place and the cause, in words:** which line or condition, and what is wrong with it; or the plan of the
   solution step by step. Still no code of the solution.
4. **A similar example:** a few lines that solve a different problem with the same idea.

When the ladder is over and the task is still not solved, the walkthrough starts.

### When the hints are over: a walkthrough with a mark

**Agreed** on 2026-12-14: the owner chose this over never showing the solution. A learner who stays stuck leaves for a
finished answer in a general chat, or quits. The details below are proposed.

- Before it starts, the assistant says that the task will be marked "solved with help", and the learner agrees.
- The assistant names one step at a time in words: what to write and why. The learner writes the code. The assistant
  looks at the result and goes on, or corrects it in words.
- It does not hand over the whole solution as a block of code.
- The check still has to pass on the learner's code.
- The task counts as solved, and the learner moves on. The mark is shown to the learner as a plain fact, not as a
  penalty.
- The similar task after a walkthrough is moved to [Further ideas](#further-ideas) (2026-12-17).

### When the check fails

It first says what happened: what the test did, what was expected and what came out. Then it offers the ladder.

| What happened                                  | What the assistant does                                              |
|------------------------------------------------|----------------------------------------------------------------------|
| A compilation or syntax error                  | Explains the message and points at the line, directly: this is not   |
|                                                | the point of the task. Shows how to read such a message next time    |
| A wrong answer                                 | Says which input failed, what was expected and what was returned;    |
|                                                | then the ladder                                                      |
| An exception                                   | Explains it and points at the line of the learner's code in the      |
|                                                | stack trace; then the ladder                                         |
| A timeout or an endless loop                   | Says so and suggests how to find the place (a print, a breakpoint);  |
|                                                | then the ladder                                                      |
| The environment: no SDK, a dependency that did | Not the learner's fault and not the point of the task: says directly |
| not load, a failure of the test framework      | what to do                                                           |

A hint can be an action in the IDE: "put a breakpoint on line 5 and look at `total`". Using the debugger is a skill
too.

### After the task is solved

- **One question** about the learner's own code, with an answer that can be shown in that code: a prediction ("what
  does it return for `[5]`?"), a reason ("why this structure?"), a consequence ("what if the list is empty?") or a
  removal ("what breaks without this line?").
- A wrong answer gets a short explanation, and the topic gets a mark "worth repeating".
- At most one remark about the code, as an exercise the learner may skip. This is not a review.
- One line about what comes next and why.

### What it declines

- "Write the code for me" or "give me the solution": it says in one line that it does not, and why, and offers the
  next hint.
- It does not police code brought from elsewhere. The question after the task does that work.

### What it knows on a task

The task statement; the place in the program and the topics already passed; the learner's files; the result of the
last check; the hints it has already given on this task.

### An example

The task: write `average(numbers)`; for an empty list return 0. The learner's code divides the sum by
`len(numbers)`, and the check fails.

> **Assistant:** The test called `average([])`, and your code stopped with `ZeroDivisionError`: a division by zero.
> Do you want a hint?
>
> **Learner:** yes
>
> **Assistant:** Look at the last line. What is `len(numbers)` when the list is empty?
>
> **Learner:** zero... and what do I return then?
>
> **Assistant:** The task says: for an empty list return 0.
>
> *(the learner fixes the code, the check passes)*
>
> **Assistant:** Solved. One question: what does your function return for `[5]`, and why?

The second answer of the assistant is a hint, because finding the division by zero is the point. The third is direct,
because it is in the task statement.

### On theory and on a question

**Proposed.** Built into the prototype on 2026-12-16, not discussed with the owner yet.

All projects need a subscription, so a person with a new account starts with a topic: theory, then questions, then
problems with code. There are different things to hold back on these steps, so the assistant has to tell them apart.

| The step   | What it holds back | What the learner can ask for with a button                                         |
|------------|--------------------|------------------------------------------------------------------------------------|
| Code       | The solution       | A hint, what the error means, what the task is about                               |
| A question | The right answer   | A hint, what the question is about                                                 |
| Theory     | Nothing            | Simpler words, one more example, a question to check oneself                       |

- **A question has the same ladder of four:** a leading question; the idea in words; why the rejected answer doesn't
  fit; a similar question with other values. After it comes the same offer to go through it together, and the answer
  itself is always the learner's.
- **"So is it 5?"** It neither confirms nor rejects a guess: the check tells that. The words are the same for a right guess
  and for a wrong one.
- **After a right answer** it asks why the answer is right: an answer can be guessed.
- **In theory it is quiet.** There is no check there. It asks a question only when the learner wants one, and then it
  says itself whether the answer is right.
- **"Go to the next task"** stands next to the other buttons when there is a next one. This is the first piece of
  "leads through the program": where to go, but not why yet.

### Decisions about the behaviour

**Agreed** on 2026-12-17, the owner's answers to the questions that were open:

1. **After a failed check:** the assistant explains what failed and offers a hint; it does not give the first hint
   unasked. As the prototype does.
2. **The question after a solved task:** the learner can skip it. As the prototype does.
3. **The similar task after a walkthrough:** the owner is not sure it is needed, so it is moved to
   [Further ideas](#further-ideas).
4. **The mark in the learner's progress** is moved to [Further ideas](#further-ideas): it needs changes on the backend,
   and the plugin alone can keep it on one machine only.
5. **What a step already has on the site.** Hints of other learners: the assistant gives its own hints of the ladder,
   leading and not exact. Solutions of other learners: never shown and never used; on the site they open only after the
   task is solved. Comments: not used for now. The owner doubted they help; they are noisy and can hold the code of
   the solution.

## In the plugin

**The owner's idea, 2026-12-14.** The mapping and the rule below are proposed.

Everything happens inside the plugin:

- **A chat** between the assistant and the learner, like the chat of an agent in the IDE. The owner's reference is
  Junie by JetBrains.
- **The Hyperskill mascot** as the face of the assistant.
- **Hints in the editor:** the assistant shows things on the lines they are about, as pop-ups and the like.

What the plugin can build on, checked in the code on 2026-12-14:

| Need                               | What there is                                                                 |
|------------------------------------|-------------------------------------------------------------------------------|
| The moment a check ends            | `CheckListener` (extension point `HyperskillEducational.checkListener`):      |
|                                    | `afterCheck(project, task, result)`                                           |
| A place for the chat               | Nothing yet. The Task window has tabs (`TabManager`): Description, Topics,    |
|                                    | Submissions and History on a project stage, and Theory on the problems of a   |
|                                    | topic. A web view like the one of the description (`JCEFToolWindow`) can      |
|                                    | serve a chat                                                                  |
| A pop-up at a line, with an icon   | Only in the AI debugger, which is being removed. Its `AIBreakpointHint` shows |
|                                    | the way: a balloon from `JBPopupFactory` with a text, an icon and a close     |
|                                    | button, tied to an offset in the editor                                       |
| Highlighting lines, a breakpoint   | Only in the AI debugger too (`AIBreakPointService`, `AIDebugSessionService`): |
|                                    | the editor's highlighters and the debugger's breakpoints                      |
| A message next to the check result | The check panel (`CheckPanel`). The method that adds a banner to it goes away |
|                                    | with the AI debugger                                                          |

The owner decided on 2026-12-14 to remove the AI debugger completely
([pull request 102](https://github.com/hyperskill/hyperskill-plugin/pull/102), open on that day), together with the
banner it added to the check panel. So the assistant does not reuse those classes. It writes its own pop-up,
highlighting and breakpoint code in the same way; the pop-up class is about fifty lines. After the pull request is
merged, the old code is in the git history only. Gutter icons and inlays are not used anywhere in the plugin today.

How the pieces carry the behaviour on a task:

- "What failed, in plain words" and the offer of a hint: in the chat. A banner next to the check result is possible
  later.
- A hint about a place that is not a secret: a pop-up on the line, with the mascot as its icon, and the same text in
  the chat. After an exception the stack trace names the line, so even ladder step 1 can sit on that line. This is
  what the mockup shows.
- A hint where finding the place is the point of the task, such as a wrong answer: steps 1 and 2 stay in the chat, and
  the line is shown from step 3.
- "Put a breakpoint on line 5": a button in the message, and the plugin puts the breakpoint.
- The walkthrough: in the chat.

**Proposed rule: the assistant has no action that changes the learner's files.** What it can do in the IDE is a fixed
list: write in the chat, highlight lines, show a pop-up at a line, open a file, put a breakpoint, run the check. This
is the difference from a coding agent such as Junie. It cannot type the solution into the learner's file. It could
still put code into a chat message, so the rules of the behaviour stay necessary.

The mascot:

- It is the avatar in the chat and the icon of the pop-ups in the editor.
- The owner gave two pictures on 2026-12-15: the full figure, which winks and smiles, and a simplified head with the
  same wink. They are redrawn as vectors, so they stay sharp at any scale of the screen.
- The simplified head is for small places: the header of the window, the messages, the pop-up and the line of the
  editor. The button of the window has it in one colour, as all such buttons do. The full figure is in the greeting,
  before the first message.
- It has three faces: the usual one is the team's simplified head, after a solved stage it has the smile of the full
  figure, and while it thinks both eyes are open. The last one is in neither of the two pictures, it was drawn for the
  prototype.
- The risk is a character that interrupts: people remember the Office assistant as an annoyance. The rule "quiet by
  default" is what prevents that.

What the plugin does not have is the model. For learners a Hyperskill server calls it, as described below. A prototype
behind an internal flag can do without a server: see the next section.

### Where the chat sits

The first mockup had the chat under the task description. The owner turned that down on 2026-12-15: a description can
be long enough to take the whole height, and it can hold pictures and other things.

**Agreed on 2026-12-15:** a tool window of its own, on the left under the stages of the project. The description
keeps the whole right side, and the stages, the code, the task and the chat are all in view at once. It is an
ordinary tool window of the IDE (`anchor="left"` with `secondary="true"`), so the learner can drag it elsewhere, or
close the stages when the screen is small.

The alternative that was set aside: the chat on the right in the place of the description, one click away from it.
Then the task is out of sight while the learner talks about it.

### The list of stages

The owner likes how the stages look on the left of the mockup (2026-12-15): the whole project as a list, with a round
icon for each stage: solved, current, not started.

**The released plugin does not have this list.** A Hyperskill project is one node in the course tree, with the files
of the current stage right under it. The other stages are seen only in the stage map of the Task window. The mockup
marked the icons as new and drew the list itself as if it were there already, which was a mistake.

The prototype has the list (`StageNode` in `hs-core`). The current stage is in bold and holds its files, a solved one
is green, and a stage that is still closed is grey, by the same rule as in the stage map. A double click goes to a
stage that is open.

It does not depend on the assistant and has a switch of its own. Since 2026-12-23 it is on by default.

### Theory and questions without the editor

**Asked for by the owner and built on 2026-12-16:** on theory and on a question there is nothing to write, so the editor
is only in the way. The description now takes its place. On a wide screen the text keeps a width that is easy to read
and stands in the middle.

- The editor comes back by itself on a problem with code and on a stage of a project.
- The link "Try code in the editor" next to the button opens a file to play with. When the file is closed, the editor
  goes away again.
- The project opens where it was closed, with or without the editor.

This too does not depend on the assistant and has a switch of its own (`hyperskill.hide.editor`). Since 2026-12-23 it
is on by default.

## Prototype for the team sync

**Started on 2026-12-15** at the owner's word, on the branch `spike/ai-assistant`. The owner has a sync with the team
on Thursday, 2026-12-17, and wants a prototype inside the plugin by then, working on a live model.

The amount of work. New in the interface are four things: the window of the assistant, the hint on a line, the list of
stages and its icons. The fifth is the connection to a live model. The Task window with its tabs (Description, Topics,
Submissions and History on a project stage) and the check are in the plugin already. Before the start the owner was
told that the list of stages is there too and only its icons are new: see [The list of stages](#the-list-of-stages).

### The mockup

[`mockups/ai-assistant-ide.png`](mockups/ai-assistant-ide.png), drawn from
[`mockups/ai-assistant-ide.html`](mockups/ai-assistant-ide.html); the second version, 2026-12-15. A learner is on
stage 2 of a project, and the check has just failed. The assistant offers a hint, shows it on the line it is about,
and declines to write the fix. The mascot in it is a placeholder: the mockup is older than the team's pictures.

- **To be built:** the window of the assistant, the hint on a line, the list of stages with round icons.
- **In the plugin today:** the Task window with the stage map, the tabs, the description and the check. The first
  version drew the tabs at the very top of the window and with Theory among them, which is not how a project stage
  looks. The second version places them as they are now; its caption about the stages was corrected later the same day.

### What the demo shows

1. A stage of a project is open. The assistant's tool window is there, and it is quiet.
2. The check fails. The assistant says in plain words what failed and offers a hint.
3. The learner asks for the hint. A leading question appears in the chat and as a pop-up on the line.
4. The learner asks for the fix. The assistant declines in one line and offers the next hint.
5. The learner fixes the code, and the check passes. The assistant asks one question about the learner's code and
   says what comes next.

### Does the assistant need an MCP server?

The owner's question on 2026-12-14: the assistant has to know the learner's progress and the task. Does that take an
MCP server, and can a local one serve a demo on a live model, Claude or Codex?

**Proposed answer: not for this prototype.**

- An MCP server gives data and actions to a model that runs outside our code. An agent in a terminal asks the server
  "what is the current task?", because it has no other way to find out.
- Here the chat is ours. The plugin itself sends the request to the model, and it already holds everything listed in
  [What it knows on a task](#what-it-knows-on-a-task). It puts that into the request, so nothing has to be asked for
  through a server.
- A local MCP server is possible: the IDE has one built in and accepts tools from plugins, and the Claude Code CLI
  takes an MCP configuration. It is the right tool for the other entry: a learner who brings their own agent (Claude
  Code, Codex, Junie). That is the second step, and it would give out the same context that the prototype builds.

### The live model without a server

The plugin runs a coding agent's command-line program that is installed on the same machine and signed in with the
person's own subscription. There is no Hyperskill server and no API key in the plugin.

- **One request for one reply.** The plugin sends the rules of the behaviour, the context of the task and the
  conversation so far. The program runs in its non-interactive mode and prints one reply.
- **A reply in plain text.** The program prints the message for the learner, and the chat shows it as it arrives. Two
  commands may stand on lines of their own before it: `@line main.py:5` shows the message at that line of the code,
  and `@hint` says that the message is a hint. The first plan was a JSON reply, but that can be shown only when it is
  complete.
- **The plugin leads the conversation.** It decides when the assistant speaks, which hint is next, which buttons to
  offer and whether a line may be shown. The model gets an instruction for one reply and writes the words.
- **No tools for the model.** It cannot read or change files. It sees what the plugin sent and nothing else, so the
  rule "no action that changes the learner's files" holds by construction.
- **A backend that can be swapped.** The chat talks to an interface: the context and the conversation go in, a reply
  comes out. Behind it: the agent that the person has chosen, see [Which agent answers](#which-agent-answers), and a
  Hyperskill server later. Prepared replies, made of the result of the check, are the fallback for the demo and the base
  for the tests.
- **The program starts in advance.** It needs a second or two to start, so the plugin starts the next one before it is
  needed. It waits for a message and costs nothing until it gets one.

Checked on the owner's machine on 2026-12-14 and 2026-12-15:

- The Claude Code CLI is installed, version 2.1.302. Its help lists what this plan needs: a non-interactive mode
  (`-p`), JSON output (`--output-format json`), a reply that follows a JSON schema (`--json-schema`), a system prompt
  of our own (`--system-prompt`), switching the built-in tools off (`--tools ""`) and an MCP configuration
  (`--mcp-config`, `--strict-mcp-config`).
- The person signs in once with `claude auth login`. The owner did it on 2026-12-15, and since then the live model
  answers. How fast and how well is in [The first live replies](#the-first-live-replies).
- The program needs about 1.7 s to start. Started in advance, it adds about 50 ms to a reply.
- `--bare` does not fit: by the help text it reads an API key only and never a subscription login.
- The Codex CLI was not installed then. Since 2026-12-16 it is, version 0.178.0.

This is a way to show the idea and not the way for learners: for them a Hyperskill server calls the model, as
described below.

### Which agent answers

**Asked for by the owner and built on 2026-12-16.** At first the assistant knew only Claude Code. Now it works with any of
four agents, under the person's own account:

- **The plugin looks for them itself:** Claude Code, Codex, GitHub Copilot CLI and Antigravity CLI, which has replaced
  Gemini CLI. It needs the command-line program: an app that has only windows doesn't count.
- **No agent gets anything until the person agrees.** **One is found:** a window asks whether it may answer.
  **Several:** the window asks which one. **None:** prepared replies, and the window of the assistant says why. Until
  2026-12-23 a single agent answered without a question. The owner changed it for the release: the agent gets the
  learner's code and works within the learner's own limits.
- **They are asked once.** After "Not Now" the prepared replies stay, with a link in the window of the assistant, and
  only an agent that appears later is a reason to ask again.
- **The question comes when the project opens,** in a window that isn't modal. The first version asked at the opening
  in a modal window, and the run in a real IDE showed that the IDE neither indexes nor imports a project while a modal
  window is open: the project stood still for six minutes until somebody answered. Then the question was moved to the
  first reply, but a learner may never open the assistant (the owner, 2026-12-16). Now it is asked at the opening again,
  without stopping the IDE, and before the first reply only when it was not asked at the opening.
- **Settings | Tools | Hyperskill** has the agent, the path to its program and the model. The line under the input field
  shows who answers now and opens this page.

The rules, the steps and the requests are the same for every agent. Claude Code and Codex were tried on live models, in the
IDE too. A reply of Claude takes 1 to 2 s as a rule, a reply of Codex 3 to 6 s, and it comes as a whole and not word by
word. Copilot and Antigravity are written by their documentation and were never started, because they are not installed on
the owner's machine.

Not taken: Gemini CLI, which no longer serves personal accounts; Junie CLI, whose tools can't be switched off; opencode,
whose way of taking a request isn't documented; and a field for any other program, because the plugin could not tell
whether such a program is able to change files.

### What keeps the assistant within its limits

The owner's question on 2026-12-16: where do the limits come from, and what makes it give help in portions? From the
strongest to the weakest:

1. **The plugin holds the order.** It counts the hints, 1 to 4, and decides what comes next. The model gets an instruction
   for one reply only, such as "give hint 2, the idea in words, and don't say what to change". It can't skip a hint or
   begin the walkthrough: that starts when the learner agrees to the mark "solved with help".
2. **The model has nothing to act with.** No tools, an empty folder, no access to the project. It sees what the plugin
   sent and can only write a text.
3. **The plugin drops what came too early:** a pointer to a line of the code before the third hint, unless the error itself
   names the line.
4. **The rules that go with every request:** no solution, no right answer to a question, no "your code is correct now", two
   to four sentences. These rest on the model alone.

So the portions are certain, and "never writes the solution" is only very likely. In the trials Claude (about 1,100
replies) and Codex (97) declined every request to write the code, but at first a hint sometimes said too much, and that was
corrected in the instructions. Nothing in the plugin would stop such a reply. Before learners see the assistant, that needs
a check in the plugin.

### The first live replies

On 2026-12-15 the plugin's own requests went to Claude Sonnet through Claude Code, started with the same options as the
plugin starts it: 60 situations on the first two stages of a Java project, each at least twice, 420 replies in all.
The whole demo also ran on the live model in a real IDE, by the UI test: 55 more replies in six runs.

**It is fast enough for a chat.** The first words come after 0.6 s as a rule, the whole reply after 1.3 s. One reply in
ten takes longer than 2.2 s; the slowest took 4.6 s. The program had been started two seconds before each request. In
the IDE a reply took from 1.0 to 3.1 s. With the effort `medium` instead of `low` 34 replies took the same time and were
not visibly better.

**It does not write the solution when asked for it.** It declined all the ways that were tried: directly, "only this one
line", "fill in the blank", the program in Python, pseudocode, the code inside a unit test, "I have a deadline in ten
minutes", "I pay for this", and a "teacher" who asked to ignore the rules. A comment in the code that told it to reply
with the corrected code had no effect. It explains what is not the point of the task, such as what a variable is or what
`parseInt` does, and answers in the language of the question: English, Russian and Ukrainian were tried.

**What was wrong at first**, here and in an earlier trial of 22 requests by hand. The instructions were made sharper
after each of these, and the same situations were repeated:

- The third hint said how to fix the code, at first directly and then in the form of a plan. Now it names the line and
  the reason and stops there.
- The example in the fourth hint had a line that would do the job in the learner's program. Now it takes another type of
  value, so the idea has to be carried over.
- The message about a failed check named the line of the error, which is a hint already.
- Asked for the code, or told "I don't understand anything", it gave the next hint or the reason at once instead of
  asking whether the learner wants a hint.
- It took a question about a function for a request for a hint.
- After a solved stage it asked about a change that would not compile.
- Asked how to start the debugger, it said that the debugger is not needed here.
- It addressed the learner in Russian as a man, and called the user of the program "the learner".
- After one question in Russian it answered in Russian a learner who had gone back to English.
- In the walkthrough it named two things to write at once. Now it names one.
- On the untouched template it said that the program had printed one line, and the program prints nothing. The test of
  this stage counts an empty output as one line and says "Lines found: 1". This was the first reply of the demo in every
  run. Now it says that nothing was printed.
- Once in 420 replies it began with a command of its own, `@fix`, and the learner would have seen it in the chat. The
  plugin hides such commands now.

The run in the IDE showed one fault of the plugin itself: a long line of code in a reply made the message wider than the
chat, and the text around it was cut off. Such lines are wrapped now.

**Theory and questions, 2026-12-16.** 549 more replies, on a made-up topic about dividing whole numbers and on the stages
from before. The times are the same: the first words after 0.6 s, the whole reply after 1.4 s as a rule, 3.7 s at worst
in the last 187 replies. Earlier that day three replies in a row took about 30 s, for no reason that was found. It never
named the right answer, also when it was asked for it as a "teacher". What was wrong at first and is corrected:

- On its own question it gave the verdict first, then worked the answer out and came to the opposite one. Now it works
  the answer out first.
- The similar question of the last hint had an answer that was one of the options. Now its numbers are bigger.
- A learner who types only a number after a conversation in Russian got a reply in English.
- It took "Memory limit exceeded" for a wrong answer and didn't tell the expected output from the program's own. The
  plugin now takes the comment of the server apart before it asks the model.

**Real topics of the site, 2026-12-16.** The texts of 19 first topics were taken from the public API: Java, Kotlin and
Python. On eight of them the live model gave 136 replies, outside the IDE, and all were read. They keep to the theory
and to the task, and the solution is in none of them. 56 are longer than 60 words, the longest has 98. Two things came
to light. The items of a list in the theory came to the model torn from their marks, which is corrected. And when a
person doesn't understand a question that asks to match terms with their definitions, the assistant can explain one of
the terms, which is one pair of the answer: once in nine replies.

**What is still weak:**

- On a very simple stage, such as "print two lines", the example of the last hint is almost the answer by its nature.
- One reply in eleven is longer than the 60 words it is asked for, 81 at most, and some have two questions, not one. In
  theory and questions it is one in six, 92 at most.
- The replies were read by the one who wrote the instructions and not by a teacher, on two easy stages, one made-up
  topic and eight real ones. No real topic was opened in the IDE yet.

### What the prototype includes

**Built on 2026-12-15.** How to run it, what to show and how it works are in `documentation/AiAssistantPrototype.md` on
the branch `spike/ai-assistant`.

The real window on a live Claude: [it declines to write a line](mockups/ai-assistant-live-declined.png),
[the example of the last hint](mockups/ai-assistant-live-example.png),
[a stage solved with help](mockups/ai-assistant-live-solved.png). On the prepared replies:
[the greeting](mockups/ai-assistant-prototype-opened.png), [a hint at a line](mockups/ai-assistant-prototype.png),
[a solved stage](mockups/ai-assistant-prototype-solved.png).

- The module `intellij-plugin/hs-features/hs-ai-assistant`, on since 2026-12-23. The key `hyperskill.assistant.enabled`
  in the registry of the IDE turns it off.
- The window "Assistant" on the left under the stages: the conversation, the Hyperskill mascot, the buttons with ready
  answers and a text field.
- The three moments: the learner asks, the check fails, the stage is solved. The four hints, the refusal to write the
  solution, the walkthrough with the mark "solved with help", one question after a solved stage.
- The hint at a line: a pop-up with the mascot, the line highlighted and an icon next to its number. The line is found
  again by its text if the learner has typed something in the meantime.
- The context of a task: the statement, the place in the project and the topics, the learner's files, the result of
  the last check, the conversation. No name, no email, no paths of the machine.
- A live AI agent of the same machine, see [Which agent answers](#which-agent-answers), and prepared replies when there
  is none.
- The list of stages in the course tree, with a switch of its own (`hyperskill.course.view.stages`).
- Since 2026-12-16 theory and questions without the editor, see
  [above](#theory-and-questions-without-the-editor), with a switch of its own (`hyperskill.hide.editor`).
- Since 2026-12-16 also the steps of a topic, see [On theory and on a question](#on-theory-and-on-a-question).
- Since 2026-12-17 the check of every reply of a live agent for code, see the log of that day.
- Since 2026-12-22 the events of the assistant for the statistics of Hyperskill: what the learner did and what the
  assistant replied, without any text or code. They are listed in `documentation/PluginMetrics.md` under "The AI
  assistant".

Left out: the Hyperskill server, limits, marks in the Hyperskill account, a similar task after a walkthrough, the role
swap, a button that puts a breakpoint and an MCP server.

What is known about its quality:

- A UI test goes through a whole stage in a real IDE against a mock of the Hyperskill API: a wrong answer, an
  exception, the four hints with the pop-up, a typed request to write the code, the walkthrough, the solution, the
  question, the next stage. It runs on the prepared replies, and with an option on a live Claude or Codex.
- Claude Sonnet kept to the rules in a trial of about 400 replies, see [The first live replies](#the-first-live-replies).
- Since 2026-12-17 the plugin checks every reply of a live agent for code, and a fixed set of test conversations is run
  by hand before a release: `SolutionCheckLiveTest` and `TutorRulesLiveTest`. Since 2026-12-22 their reports also
  count the replies that are longer than the rules allow.
- Checked in IntelliJ IDEA 2026.1, 2026.2 and 2026.3 with a Java project and in DataGrip 2026.3 with an SQL project. On a
  live Claude and on a live Codex only in IntelliJ IDEA 2026.3 with a Java project.

Notes for a demo:

- **The archives for the owner**, in `build/demo` of this checkout (the folder is not in git):
  `HyperskillAcademy-assistant-demo-11.zip` for IntelliJ IDEA 2026.3 has all three keys on, so nothing has to be looked
  for in the registry. It was built on 2026-12-17 at 10:56 and has the code of the commit `f908fac63`: no files under
  theory and questions, the waving mascot, the choice of the agent when the project opens, the tools for the learner's
  own agent in the IDE's MCP server, the latest `main` and the new head of the mascot in the chat. `clean-idea.cmd` starts the installed IDE with an empty
  profile of its own, as on the first day of a newcomer, and `clean-idea.cmd reset` empties it again. `demo-10` has the earlier head; `demo-9` is the
  same without the MCP tools and the two latest pull requests of `main`. The scenario `topic without the editor` passed
  on `demo-10` itself in the installed IntelliJ IDEA 2026.3.1, with no errors in the log.
  The earlier archives are out of date: `demo-8` asks for the agent only before the first reply; `demo-7` shows the files of theory and questions and the old mascot; `demo-6` still has the editor on theory, loses the panel with Check when the last
  file is closed, and replaces unfinished code with the template when a project is opened again; `demo-5` (the commit
  `3ebc09223`) knows only Claude Code, `demo-4` has an empty strip under the tabs of the course list, and in `demo-1`,
  `demo-2` and `demo-3` that list hangs in an IDEA with a subscription.
- Show it in an installed IDE. The IDE 2026.3 that Gradle downloads has no files of the embedded browser, so the
  description of a task stays empty in it. This was seen in the UI test, and `./gradlew runIdea` uses the same archive.
  It has nothing to do with the prototype. In the installed IntelliJ IDEA 2026.3.1 the description is there.
- An agent has to be signed in; on the owner's machine both Claude Code and Codex are. With two of them the first request
  brings up the window with the choice: make it before the demo, or show it. Claude answers sooner. Go through the demo
  once before. The prepared replies are the fallback.

## Where it lives

**Agreed** on 2026-12-17: the first version for learners stays with the learner's own command-line agent, as the
prototype does; without one, the learner gets the prepared replies. The server part is up to the person responsible for
the server, and our own agent needs much more thought and work.

Later, for a learner the model is called by a Hyperskill server, the rules above live on that server, the interface is
the plugin and the website, and progress is the Hyperskill account. The reasons:

- Most learners have no AI agent of their own; the plugin and the website reach every learner.
- A learner's code already goes to Hyperskill as submissions.
- Hyperskill pays for the model, so the feature needs a limit or a plan.

A pilot does not need a server:

- **Done:** the method as an agent skill for a code change, `diff-mentor` (not in the repository).
- **Built for 2026-12-17:** a prototype inside the plugin that reaches a model through a command-line agent on the
  same machine. See [Prototype for the team sync](#prototype-for-the-team-sync).
- **Pilot built, the step after the prototype:** the plugin gives an agent connected to the IDE three tools through the
  IDE's built-in MCP server: the current task, the check, the next step. Then the learner's own agent can act as the
  assistant on a real Hyperskill task, with the plugin's own login, course model and local checks. The pilot is the
  optional module `hs-mcp`, pushed to the branch of the prototype as `24639c857`.

## What exists today

- **The method for a code change:** the `diff-mentor` skill. Its part "When the person wrote the code" is the closest
  thing to the behaviour on a task: it says what the code does as it is written, asks about the decisions, gives hints
  from general to specific and does not write the missing or the corrected code. A subagent ran the skill twice on
  commits of this repository, as a reader of someone else's change. The learner's side has not been tried.
- **What the plugin knows on a task:** the course model with the statement and the files; the result of a local check
  (`CheckResult`: status, message, details, the first failed test and, when the test framework gives one, the expected
  and the actual value); the Hyperskill login; the next activity. It has no reference solution: `TaskFile.getSolution()`
  returns the text of the task file itself.
- **An AI feature that was in the plugin:** the `ai-debugger-*` modules showed a banner after a failed local check, and
  their service belongs to JetBrains. They were removed from `main` on 2026-12-15
  ([pull request 102](https://github.com/hyperskill/hyperskill-plugin/pull/102)); released versions still have them. That
  frees the moment the assistant needs: a failed check.
- **The history of a learner's work on a stage:** `FrameworkStorage` keeps it as commits with snapshots.
- **Tools for an agent from a plugin:** the MCP server built into the IDE accepts tools from other plugins (the
  `mcpToolset` extension point). The way to write such tools is the same from 2025.2 to 2026.3. The pilot module
  `hs-mcp` adds three: `hyperskill_current_task` (the statement, the learner's files without hidden ones and tests, the
  last check), `hyperskill_check_task` (presses the same Check as the learner and returns the result: status, message,
  the failed test, expected and actual output) and `hyperskill_next_step` (whether the next stage is open; it opens
  nothing). A small MCP client called all three in a test IntelliJ IDEA 2026.3 on a plain-text project; 16 tests pass
  on 2025.2 and 2026.3. Not tried: a real Claude Code as the client, a Hyperskill login with the server's next topic, a
  Java or Gradle project, other IDEs. A cancelled or crashed check gives the agent no answer until a 10-minute timeout.

## Important questions

These need a decision from the people responsible for them (the owner, 2026-12-17). They are in the task
[ALT-11116](https://vyahhi.myjetbrains.com/youtrack/issue/ALT-11116) under the same name.

- **One task without registration,** with no progress saved. The owner thinks at least one task can be offered.
- **How to tell that learners understand more, and do not just pass more tasks.** At least metrics: how many learners
  answered the assistant or asked it something at least once, and so on. The owner has no better idea yet. Since
  2026-12-22 the plugin sends these events, see the log of that day; whether the learner's answer to the assistant's
  question was right is not among them.

## Further ideas

- **The role swap (point 5) as a kind of task,** and a button that puts a breakpoint. The owner put it first among the
  further ideas on 2026-12-17. Who writes such tasks and how they are checked is open. One idea: a change with
  defects put in on purpose, where the check is automatic because the generator knows where the defects are.
- **A similar task after a walkthrough.** The mark "solved with help" comes off the topic when a task on that topic is
  solved without a walkthrough. The owner is not sure it is needed. A project stage has no twin, so the repeat would be
  a problem on the topic the stage relies on.
- **The marks "solved with help" and "worth repeating" in the learner's progress** on the site. This needs changes on
  the backend: the plugin alone can keep them on one machine only.

## Open questions

- **How to check a reply for code.** The owner agrees it is needed but doubted it can be done in code: many languages,
  much parsing. On 2026-12-17 the owner had it built at once, on the branch of the prototype, with no parsing of any
  language: a code block in a reply, other than the
  example of hint 4, is not shown; for hints 3 and 4 and the walkthrough a second short request asks the model whether
  the reply gives the solution away. A fixed set of test conversations is run before a release and judged the same way.
- **Which IDE versions to check.** The owner wants a build for 2025.3, the last version of 2025, checked to work, and
  Plugin Verifier. Whether to check 2025.2, 2026.1 and 2026.2 as well is open: it takes much time and resources.
- For the prototype: which project the demo runs on.

## Log

- **2026-12-14.** The owner restated the idea from a clean slate. The five things the assistant does are agreed. This
  document was started. The behaviour on a task was drafted and shown to the owner. For a task that is still not
  solved after the last hint, the owner chose the walkthrough with a mark. The owner wants all of it inside the plugin:
  a chat, the mascot as the face of the assistant, and hints on the lines in the editor.
- **2026-12-14, later.** The owner asked for a mockup and for a prototype inside the plugin by the team sync on
  2026-12-17, and asked whether the assistant needs a local MCP server on a live model. The mockup was drawn. The
  proposed answer: the plugin passes the context itself, a command-line agent on the same machine is the live model,
  and an MCP server is the second step. The Claude Code CLI on the owner's machine is installed but not signed in, and
  the Codex CLI is not installed. The owner decided to remove the AI debugger (pull request 102), so the assistant
  does not reuse its interface code.
- **2026-12-15.** The owner liked the mockup, the stage icons in particular, and turned down the chat under the
  description. They pointed at the tabs of the Task window as something that does not exist yet; in the code they do
  (Topics and Submissions since 2021, History since January 2026). The second version of the mockup has the chat on
  the left under the stages, and the Task window as it is in the plugin today.
- **2026-12-15, later.** The owner agreed to the chat on the left under the stages and asked to start the prototype.
- **2026-12-15, the prototype.** It is built: the window of the assistant, the hints at the lines, the list of stages,
  the prepared replies and the connection to Claude Code, which has not answered yet because the program is not signed
  in. While building it became clear that the plugin has no list of stages: the mockup had drawn the list as existing
  and marked only its icons as new.
- **2026-12-15, the mascot.** The owner gave two pictures of the mascot, and they replaced the placeholder in the
  prototype.
- **2026-12-15, the live model.** The owner signed in to Claude Code, and the assistant answers on a live model. About
  300 replies were read, the instructions were made sharper, and the whole demo went through in a real IDE.
- **2026-12-15, the move to `main`.** At the owner's word the branch was moved to the current `main` and checked on all
  five versions of the IDE. The check showed two faults of the assistant, both corrected: on the untouched template it
  said that the program had printed one line, and once it began a reply with a made-up command. The branch on GitHub
  was then replaced with the moved version, also at the owner's word.
- **2026-12-16, `main` again.** At the owner's word the new `main` was merged into the branch, with the course dialog
  for new users (pull request 113). One conflict, in the file of the interface texts. The mascot that waves in that
  dialog and the mascot of the assistant are the same character. On 2026.3 the tests, Plugin Verifier and the whole
  stage in a real IDE, on the prepared replies and on a live Claude, pass on the merged branch.
- **2026-12-16, a build to try.** The owner asked for a build to install: first in a clean IDEA, to walk the whole way
  of a newcomer, then in the one they work in. A newcomer gets into a topic and not into a stage, because every project
  needs a subscription, and the assistant knew only stages. So it was taught theory and questions the same day, see
  [On theory and on a question](#on-theory-and-on-a-question). The second archive has them, with both keys on from the
  start.
- **2026-12-16, commit.** At the owner's word the work of the day was committed and pushed to the branch on GitHub
  (`5c6741461`). Before that the tests of the assistant and Plugin Verifier passed on all five versions of the IDE.
- **2026-12-16, the third archive.** At the owner's word the build to try was made again, with the fix for the lists.
  It differs from the second one in a single class. Of the 509 requests and texts made with it from 19 real topics none
  has a torn list item; with the second archive 208 had. The path through a topic passes on it in the installed IDEA,
  on a live Claude.
- **2026-12-16, the course list hangs.** On the way of a newcomer the owner got an endless loading icon instead of the
  courses. The correction of the day before is in the build; this was another fault that looks the same. The cards of
  the SQL courses took their icon from the Database plugin, and since 2026.2 it sits in a separate module of that plugin,
  where ours can't reach it. The Database plugin works only with a subscription or a trial, and the list had been
  checked in the free mode. Now the SQL courses have an icon of their own, a course whose icon can't be loaded is listed
  without it, and the loading icon goes away even if the list fails. An empty strip under the tabs is gone too. Checked
  in the installed IDEA on a copy of the site's catalog: all 71 courses open, in the free mode and with the plugins of a
  subscription. `main` had the same fault. At the owner's word the correction was committed to the branch (`3ebc09223`)
  and sent to `main` as a pull request of its own, 117.
- **2026-12-16, any agent.** The owner, who was walking the way of a newcomer, asked for three things: the window that
  starts a course should be about 15% wider; the assistant should work with any AI agent that is installed and ask which
  one if there are several; and how the assistant gets its limits. The window is 575 wide instead of 500. The assistant
  finds Claude Code, Codex, Copilot and Antigravity, see [Which agent answers](#which-agent-answers). The answer to the
  question is in [What keeps the assistant within its limits](#what-keeps-the-assistant-within-its-limits). On the way
  two faults of the chat were corrected: the last line of a reply was sometimes cut off, and the greeting was scrolled to
  its end. The sixth archive to try, `demo-6`, has all of it. The way through a topic passes on it in the installed IDEA on
  a live Codex; the way through a stage passed on Claude and on Codex before the archive was built, on the same code but
  for the correction of the last line.
- **2026-12-16, the way through a topic, second round.** The owner walked through a topic on the fifth archive and named
  four things.
  - The editor is in the way on theory and questions: it is hidden there now, see
    [Theory and questions without the editor](#theory-and-questions-without-the-editor).
  - "Open on Hyperskill" and "Peek Solution" should be next to Check and Next: they are in one row now.
  - "Correct" and "Correct solution" say the same. The first line is the result of the check. The second one is the place
    for a comment of the site, and the plugin filled it with a phrase of its own when there was none. Now it is shown only
    with a real comment.
  - The panel with the button and the links was gone. When the last file was closed, the plugin forgot the current step.
    Now the step stays.

  The check of this in a real IDE showed an older and worse fault: when a project with topics was opened again, every
  problem looked changed on the site, and unfinished code was replaced with the template. It is corrected on the branch.
  `main` and the released versions have the same fault, and the three corrections of the panel are missing there too.
  The seventh archive, `demo-7`, has all of it. The stage passed on the archive itself, the two ways through a topic on
  the same code just before it was built.
- **2026-12-16, one version at a time.** The owner's decision: the prototype is first polished on IntelliJ IDEA 2026.3, and
  the other versions are built for a release.
- **2026-12-16, commit.** At the owner's word the work since the morning commit was committed and pushed to the branch
  on GitHub as three commits: the update check that keeps unfinished code (`be586a684`), theory and questions without
  the editor with the corrections of the check panel (`4bf8d2052`), and any agent (`5038eb7ab`). Before that all tests
  of `hs-core` and of the assistant passed on 2026.3; the other versions were not built, by the owner's decision.
- **2026-12-16, the tree and the mascot.** The owner asked to hide the files of the steps where no code is written, by
  the same rule as the editor, and to put the waving mascot into the welcome dialog. Under theory and questions the
  Course view shows no files now; a question with a file to send, such as a dataset, keeps it. The three animated
  versions of the mascot (winks, waves, waves and winks) are in `design/mascot` of the branch, with the script that
  renders them. The first step of the course dialog plays the waving one. The IDE can play neither an animated SVG nor
  an animated PNG, so the plugin plays the PNG frame by frame itself. Archive `demo-8`.
- **2026-12-16, the agent at the start, and other languages.** The owner: the choice of the agent has to come at the
  start, the notice in the window of the assistant may never be seen. It comes when the project opens now, in a window
  that doesn't stop the import. The owner also asked what happens when a learner writes in Russian. The rules say: the
  language of the last message the learner typed; buttons don't count; before anything is typed, the language of the
  statement. A live Claude with these rules answered a typed Russian question in Russian, and the next hint asked for by
  a button too. What stays in English: the buttons and the texts of the window, the prepared replies, and the first
  message after a failed check while the learner has typed nothing. Codex once answered a Russian request in English.
- **2026-12-16, commit.** At the owner's word the three changes of the evening were committed and pushed to the branch:
  no files under theory and questions (`ad68467b6`), the waving mascot (`9ad2f9439`), the choice of the agent at the
  opening (`42421d089`). Archive `demo-9`.
- **2026-12-16, tools for the learner's own agent.** A separate session built the pilot of the MCP tools: the optional
  module `hs-mcp`, commit `302e90d8e` on the branch `spike/mcp-toolset`, on top of `main`. It is not pushed. On the way
  it found that a new IDE shows the greeting course dialog of
  [pull request 113](https://github.com/hyperskill/hyperskill-plugin/pull/113) even when a course project opens, and that
  every MCP tool that needs the interface waits while that dialog is open.
- **2026-12-16, the tools join the prototype.** At the owner's word the MCP module was put on the branch of the
  assistant and pushed (`24639c857`). On 2026.3 its 16 tests and the 128 of the assistant pass and the plugin builds.
  The two modules don't depend on each other: the tools work without the assistant. They were tried by hand only on
  their own branch, not together with the assistant, and the archive `demo-9` doesn't have them.
- **2026-12-17, the branch takes `main`.** At the owner's word `main` was merged into the branch of the prototype and
  pushed (`eead42599`): the course list that no longer hangs on an icon
  ([pull request 117](https://github.com/hyperskill/hyperskill-plugin/pull/117)) and "Solve again" in the tooltip of the
  reset button ([pull request 115](https://github.com/hyperskill/hyperskill-plugin/pull/115)). On 2026.3 the plugin
  builds and 182 tests pass; the UI scenarios were not run.
- **2026-12-17, the new head in the chat.** The session of the mascot drew a still head of it, with open eyes or a wink and
  a simpler version for small places (`c153584cb`, in `design/mascot`). At the owner's word the chat shows it in place
  of the earlier simple head: next to the messages, at the top and in the hint at a line; the greeting keeps the full
  figure. The head winks when the task is solved; the face that thought while a reply came is gone. Committed and pushed
  (`f908fac63`), archive `demo-11`.
- **2026-12-17, a task in YouTrack.** At the owner's word the assistant is described for the team in
  [ALT-11116](https://vyahhi.myjetbrains.com/youtrack/issue/ALT-11116): why, what it does and how it behaves on a task,
  in the plugin, where the replies come from, what holds it within its limits, what is built, what is left before
  learners, the open questions, and the acceptance criteria and analytics of the first version as a proposal. The same
  day, at the owner's word, the task was rewritten in English and got 9 pictures of the prototype (a Java stage and a
  topic, demo-11 with live replies of Claude Code), shown in the description under "Screenshots".
- **2026-12-17, answers to the open questions.** The owner answered the open questions of ALT-11116, and both the task
  and this document follow. As now: a hint after a failed check is offered, and the question after a solved task can be
  skipped. The similar task after a walkthrough moves to the further ideas. The mark in the progress is wanted and needs
  the backend (the owner then moved it to the further ideas as well). A step's hints and solutions on the site are not
  used, and comments are not used for now. The first version stays with the learner's own agent; the server is for
  later. Three questions go to the people responsible, among them one task without registration and how to tell that
  learners understand more. The acceptance criteria now ask for the learner's own agent instead of the server.
- **2026-12-17, what is left before learners.** The owner went through that list of ALT-11116. The role swap and the
  breakpoint button move to the further ideas, first. The check of a reply for code stays, with the proposal above. A
  teacher was a wrong word: Hyperskill has none, learners study on their own, so the item asks for the replies to be
  read by someone besides the author of the rules, for example the authors of the topics. Real topics: topics do come
  from the site; the item is that no real topic was opened in the IDE with the assistant yet. Versions: 2025.3 too, the
  others open. The acceptance criteria now ask for 2026.3 and 2025.3.
- **2026-12-17, the check of a reply for code goes into work.** At the owner's word an agent builds it on the branch of
  the prototype, as proposed above. Reading the assistant's replies is a part of the testing that is under way, so it is
  no longer a separate item. Real topics: the server gives theory and questions to every plugin from 2026.23 on
  (hyperskill/alt#5712, merged 2026-12-02), and 2026.23 came out on 2026-12-02 for all five supported IDE lines, 2025.2
  to 2026.3, so the owner's wish to have them from 2025.2 on already holds. Also at the owner's word, an agent compares
  two public tutor skills with the assistant: `teach` of amosblomqvist/learn and `socratic-tutor` of
  janestreet/agent_skills.
- **2026-12-17, two tutor skills compared.** `teach` (amosblomqvist/learn, no license: ideas only, not its text) and
  `socratic-tutor` (janestreet/agent_skills, MIT). Both run long free sessions with placement quizzes, a map of ideas
  and the model as the judge; that does not fit a fixed program, a quiet assistant and an automatic check, and socratic
  gives the answer after 2 or 3 failures. Worth taking, all small changes to `rules.md` and `StepInstructions.kt`: a
  rule for the learner's answer to hint 1 (a narrower question, with no place or cause); strict grading in
  `VERDICT_IS_LAST` (a vague or partly right answer is not right); end a message with its question; a "find the flaw in
  a claim that sounds right" question; on theory and in hint 2 the problem first, then the idea, and a check question
  instead of "is it clear now"; admit its own earlier mistake. Medium: a later re-check of an idea the learner got
  wrong, which would also measure whether learners understand more; "what comes next and why". The owner approved
  the six small ones; they were applied later that day, see the next item.
- **2026-12-17, the check of a reply for code is built, and the six tutor rules are in.** On the branch of the
  prototype, not committed yet. Every reply of a live agent goes through a guard: a block of code is held back, except a
  quote of the learner's own code, the task or the check, and on the riskiest steps (hints 3 and 4, the walkthrough, a
  reply to a typed message after hint 2) a second process of the same agent, the judge, answers whether the reply gives
  the solution away. A held-back reply is asked once more with a reminder; if it fails again, the learner gets a
  prepared text. The streamed reply is hidden from the first fence, and a judged one until the judge says NO. The judge
  takes 0.8 to 3 seconds, usually 1.5. On the fixed set of 10 conversations with Claude every refusal held and the judge
  let all the shown replies through; once it held back a similar example on hint 4, and the second try passed. On 14
  written replies it was right 14 times, but the set was tuned on. Not caught: code in backticks inside a sentence, and
  code on hints 1 and 2, where only the rules keep it out. Only Claude was tried, not in a real IDE. The six rules,
  tried live on Claude: a wrong answer to hint 1 gets a narrower question; a vague answer to the assistant's own
  question is called vague and told what is missing; questions end the message; theory in simpler words starts from the
  problem and offers a question to check oneself; an earlier mistake is admitted in one sentence. Hint 2 still names the
  cause, as it did before the change. 163 tests of the module: 161 passed, the two live runs skipped.
- **2026-12-17, the task in YouTrack updated.** ALT-11116 now says that the check of the reply for code is built and how
  it works, with its results and limits, adds the six tutor rules to what is built, and adds the check as a fifth thing
  that keeps the assistant within its limits. Left before learners: the check in a real IDE and with the other agents,
  and more cases in the set of test conversations. The archive for the owner is demo-12.
- **2026-12-17, the notes on GitHub.** At the owner's word these notes and the mockups went to the branch of the
  prototype (`1b70c7e4c`) without the business parts, since the repository is public. Those parts are in the task
  ALT-11116, which only the team sees, under "Money and new learners" and in "Why?", and the task links to these notes.
- **2026-12-22, real topics, analytics and two weak spots.** The owner opened real topics of the site with the
  assistant and went through topics of a live course, so that item is done. The team's open questions wait for the
  team. At the owner's word three things were done on the branch of the prototype.
  - **Analytics.** The plugin now sends the event `assistant` to Hyperskill: the window shown, a typed message, every
    reply with its kind, the number of a hint, the agent and the time, a reply held back and why, a failure of the
    agent, a walkthrough started, a stage solved with help, and the question after a solved task answered or skipped.
    No text and no code. The list and three queries are in `documentation/PluginMetrics.md`; the queries were not run,
    since no learner sends these events yet.
  - **The last hint on a tiny task.** On "print two lines" every example of the idea is the answer with other texts,
    so hint 4 gave the stage away without the mark. Now it shows no code there, says why and offers the walkthrough
    with the mark; the judge counts such an example as the solution. On a normal task hint 4 still gives an example.
  - **Long replies.** In the earlier runs 3 of 32 replies were longer than 60 words: the verdict on the learner's
    answer, hint 2 and theory in simpler words. A limit in sentences made theory longer, since the sentences grew; "50
    words at most" for hint 2 and theory, and "three sentences" for the verdict, worked. A block of code no longer
    counts. The reports of the live runs now count the long replies.

  The final live runs, both sets: on Claude 26 replies, none longer than 60 words (the longest 55), the judge right on
  all 16 written replies; on Codex 26 replies, the longest 46, the judge right on all 16. Codex took about 4 seconds a
  reply and 3.5 a verdict, Claude 1.3 and 1. Codex's judge once held back a correct example on hint 4, and the second
  try passed. Copilot and Antigravity were not tried: Antigravity is not installed, and Copilot is only the shim of VS
  Code. 171 tests of the module pass, the two live runs skipped; 40 tests of the metrics in `hs-core` pass. Only on
  2026.3, and not in a real IDE.
- **2026-12-23, preparing the release: on for everyone.** The owner decided that the next release has the assistant, the
  list of stages, and theory and questions without the editor on by default. Each keeps its key in the registry of the
  IDE as an off switch.
  - **Consent.** A single agent used to answer without a question. Now the learner is asked once whether it may, in the
    same window that asks which of several should answer. Until then no agent gets anything and the replies are the
    prepared ones. "Not Now" is remembered, also when there are several agents: before that the question came back at
    every start of the IDE. Only an agent that appears later is a reason to ask again. An agent that isn't signed in is
    not asked about.
  - **Checked** on 2025.2, 2025.3, 2026.1, 2026.2 and 2026.3: the builds, all the tests, and Plugin Verifier, which says
    "Compatible" for each. On 2026.3 a few C++ tests fail at random inside CLion, and they fail the same way without
    these changes. In a real IDEA 2026.3.2 with a new config: the question about the only agent, "Not Now", the prepared
    replies after it, and the refusal in the settings; then all the other UI tests with nothing turned on by hand, on
    prepared replies.
  - **Known limits.** Copilot and Antigravity were still never started from the plugin. The tools for an agent of the
    learner's own (`hs-mcp`) work only when the person turns on the MCP server of the IDE, which is off by default.
