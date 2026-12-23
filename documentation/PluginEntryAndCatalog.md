# Plugin entry and in-IDE catalog

**Status:** Stages 1 and 2 are implemented in the branch `feature/plugin-entry` (see "Stage 1 as implemented" and
"Stage 2 as implemented"); Stage 2 came from `feature/course-catalog`. Written on 2026-12-14 against `main` at
`b4fabfc9e`, updated on 2026-12-15 with the answers of the server's code, the catalog before logging in and the
course dialog that opens after the installation.

## Why

Hyperskill needs new ways to reach learners. The plugin is the only part of Hyperskill that lives inside JetBrains
IDEs and JetBrains Marketplace, where many of its learners used to come from, but today it only receives the people
the website sends: a person who installs it from Marketplace has to leave for the browser before there is anything to
do in the IDE.

The goal: a person who installs the plugin without a Hyperskill account reaches the first solved task without leaving
the IDE, apart from the one browser round trip that signing up through OAuth needs.

## The path before Stage 1

1. **Marketplace page.** [`description.html`](../intellij-plugin/description.html) tells the reader to choose a course
   in the catalog on the website and to click **Solve in IDE** there.
2. **After installation** nothing is shown.
   [`InitializationListener.init`](../intellij-plugin/hs-core/src/org/hyperskill/academy/learning/InitializationListener.kt)
   checks the built-in server port, fills the recent courses and warns about Edu IDEs. There is no greeting.
3. **Entry points.** The **Hyperskill Academy** tab of the Welcome screen
   ([`WelcomeScreenTab`](../intellij-plugin/hs-core/src/org/hyperskill/academy/welcomeScreen/WelcomeScreenTab.kt)), which
   is visible only while no project is open, and **File | Hyperskill Academy | Browse Courses**
   ([`BrowseCoursesAction`](../intellij-plugin/hs-core/src/org/hyperskill/academy/learning/newproject/BrowseCoursesAction.kt)),
   which opens the same panel in a dialog titled "Select Course".
4. **Not logged in.**
   [`HyperskillCoursesPanel`](../intellij-plugin/hs-core/src/org/hyperskill/academy/learning/stepik/hyperskill/newProjectUI/HyperskillCoursesPanel.kt)
   shows a banner with one button, **Log in to Hyperskill**, but only if courses were opened in this IDE before.
   Someone who has never opened one gets the empty list, item 6, so a new person never saw the button. It opens
   `/oauth2/authorize/` in the browser with `utm_source=ide&utm_medium=ide&utm_campaign=ide&utm_content=login`
   ([`HyperskillConnector`](../intellij-plugin/hs-core/src/org/hyperskill/academy/learning/stepik/hyperskill/api/HyperskillConnector.kt)).
5. **Logged in.**
   [`HyperskillPlatformProvider.doLoadCourses`](../intellij-plugin/hs-core/src/org/hyperskill/academy/learning/stepik/hyperskill/newProjectUI/HyperskillPlatformProvider.kt)
   lists the project selected on the website (the `project` field of `GET api/profiles/current`) and the courses that
   were opened in this IDE before. Nothing else: the plugin has no catalog.
6. **Empty list.**
   [`HyperskillSelectTrackPanel`](../intellij-plugin/hs-core/src/org/hyperskill/academy/learning/stepik/hyperskill/newProjectUI/HyperskillSelectTrackPanel.kt)
   shows "Choose your course" with a **Get Started** button. The button opens
   `https://hyperskill.org/courses?utm_source=plugin_ha&utm_medium=plugin&utm_campaign=ha` and closes the dialog. The
   person continues on the website and comes back only through **Solve in IDE**.

### What the dialog shows for each learner state

A learner can have a course without a project and a project without a course.
The plugin reads only the project: `HyperskillUserInfo` in
[`hyperskillAPI.kt`](../intellij-plugin/hs-core/src/org/hyperskill/academy/learning/stepik/hyperskill/api/hyperskillAPI.kt)
maps `project` and no course field.

| Learner state               | Before Stage 1                                                         | After Stage 1                                                                 |
|-----------------------------|------------------------------------------------------------------------|-------------------------------------------------------------------------------|
| Not logged in               | "Choose your course" with **Get Started**; the login banner only if courses were opened before | Banner with **Create a Free Account** and **I Already Have an Account** |
| Nothing selected            | "Choose your course", **Get Started** opens the website and closes the dialog | The same, but the dialog stays and shows the choice once the learner is back |
| Course without a project    | The same as "nothing selected": the selected course is invisible       | A card of the course with **Start Learning**                                  |
| Project without a course    | A card of the project with **Start**                                   | No change                                                                     |
| Course and project          | A card of the project with **Start**; the course itself is not shown   | No change                                                                     |

Courses opened in this IDE before are listed in every logged-in state.

### What the IDE can already open

- **A project stage**: `HyperskillOpenProjectStageRequest(projectId, stageId)`. Without a selected project
  [`HyperskillProjectAction.openHyperskillProject`](../intellij-plugin/hs-core/src/org/hyperskill/academy/learning/stepik/hyperskill/courseGeneration/HyperskillProjectAction.kt)
  answers "Please select a project".
- **A step of a topic**: `HyperskillOpenStepRequest(stepId, language)`. It opens in the `<Language> Problems` IDE
  project and needs no selected project.
- **The next activity of the study plan**: `GET api/learning-activities/next`, used by `getNextStudyPlanActivity` in
  [`HyperskillUtils.kt`](../intellij-plugin/hs-core/src/org/hyperskill/academy/learning/stepik/hyperskill/HyperskillUtils.kt).
  It handles "learn a topic" and "implement a stage". It is called only after a topic is completed inside an IDE
  project that is already open, and it takes the language from that project.

So the pieces for "continue my course in the IDE" exist. What is missing is a way to start from the dialog.

## What the server offers

Read in the code of the website and the backend on 2026-12-15. The plugin's OAuth token works with all of these.

- **A course is a track.** `GET api/tracks` and `GET api/tracks/{id}` are public. A track has `id`, `title`,
  `description`, `is_free` and the ids of its `projects`. It has **no language and no level**.
- **Projects.** `GET api/projects?ids=1,2,3` gives each project's `language` (the request language: `python`, `java`,
  `kotlin`…) and `is_free`. The language of a course is the language most of its projects are in.
- **The choice.** The profile (`GET api/profiles/current`) has `track_id` and `track_title` next to `project`.
  The website saves a choice with `PUT api/profiles/{user_id}` and `{"id": …, "track_id": …}` or `{"id": …,
  "project": …}`.
- **Free accounts can't select a project**: the server answers 400 "Please upgrade Subscription to PREMIUM to select a
  Project". A free account learns topics only.
- **The next activity.** `GET api/learning-activities/next` gives a topic (type 10) or a stage (20) to open, or
  something only the website has: choosing a course (100), a diagnostic test (90), a survey (80), "tell about
  yourself" (70, only after 3 topics), stage feedback (21). It carries no language.
- **Signing up.** The website's `/register` page honors `?next=`, but a person who is already logged in on the website
  is sent straight to `next`, and the SPA has no route for `/oauth2/authorize/`: it shows a 404. So both buttons open
  the OAuth page, which offers to sign up itself. The sign-up button marks it `utm_content=signup`.
- **Frontend events.** `action` is free text up to 64 characters, so new actions need no change on the server.
  Events need a logged-in user.

## Proposal

### Stage 1: entry, in the plugin only

The plan as written before the implementation; see "Stage 1 as implemented" for what changed.

1. **Greeting after installation.** One notification, shown once, with a button that opens the course dialog. Most
   installations happen from **Settings | Plugins** with a project open, where the Welcome screen tab is not visible.
   `InitializationListener` already has the hook (`pluginLoaded`, `appFrameCreated`) and the "do once" flags.
2. **Signing up.** Replace the single **Log in to Hyperskill** with **Create a free account** as the main button and
   **I already have an account** next to it. Both open the same OAuth page. The banner text says what the person gets,
   in the words of the Marketplace description.
3. **Get Started keeps the dialog open.** After the website opens, the dialog stays and reads the choice again when
   the IDE becomes active or when the person clicks a refresh link. A selected project then appears as a card with
   **Start**. This covers "project without a course" and "course and project".
4. **Continue a course without a project.** When the next activity of the study plan is a topic, show a
   **Continue learning** card that opens its first step in the `<Language> Problems` project. It reuses
   `learning-activities/next` and `HyperskillOpenStepRequest`. Two things are needed, see the open questions: the
   selected course in the profile, to show its name, and the language for the first step.
5. **Texts.** The tab description still says "Our collaboration empowers users…" (`hyperskill.courses.explanation`),
   the dialog is titled "Select Course", and the default card says "Log in and select a project based on your
   proficiency level". Rewrite them for a person who has never seen Hyperskill.
6. **Events.** Send the steps of the path through the existing `POST /api/frontend-events`
   (`HyperskillMetricsScheduler`), see "Measuring".

### Stage 1 as implemented

1. **Greeting.** `InitializationListener` shows "Hyperskill Academy is installed" with **Choose a Course** once: on
   the first start of a plugin version with the greeting, if the learner isn't logged in and has opened no Hyperskill
   course in this IDE. Not in an Edu IDE or on a remote development server. Someone who updates the plugin and has used
   it before doesn't get it. Later the course dialog itself took the place of the notification, see "Stage 2 as
   implemented", item 6.
2. **Signing up.** The banner has **Create a Free Account** (the default button) and **I Already Have an Account**. It
   is shown to every learner who isn't logged in, whether or not they have opened courses.
3. **Get Started** keeps the dialog open, says "Choose a course on hyperskill.org and come back to the IDE", and loads
   the list again each time the IDE is activated, until something shows up. The **I've chosen a course** link loads
   it at once.
4. **The course card.** A course selected without a project is the first card of the list, named as on the website,
   with **Start Learning**. Its language is the most common one among its projects that the plugin knows; if there is
   none, no card is shown and the IDE log says why. **Start Learning** asks for the next activity:
   - a topic: its first step opens in the `<Language> Problems` project, the same way **Solve in IDE** opens it, and
     the dialog closes; a step type the IDE can't show opens on the website;
   - a stage (Premium only): the project opens;
   - anything else, or no activity yet: the study plan opens on the website and the dialog stays.
5. **Texts.** The dialog is titled "Hyperskill Academy"; the banner, the tab description and the empty list say what
   the person gets and what to do.
6. **Events.** `course_dialog` (what opened the dialog), `sign_up` on `login`, and `source: course_dialog` on
   `open_in_ide` for **Start Learning**. See [`PluginMetrics.md`](PluginMetrics.md).

### Stage 2: catalog in the IDE

- **What is listed.** Courses and projects, because either can be selected without the other. On top a "Continue"
  group with what the learner already has, then what fits the current IDE, then the rest.
- **What fits the IDE.** The dialog already validates a course against the IDE: the language needs a configurator,
  and missing plugins are offered for installation (`CourseValidationResult`, `PluginsRequired`). The catalog uses the
  same check to sort and to mark the entries, so a PyCharm user sees Python first and is not offered a course that
  cannot open.
- **Before logging in.** If the catalog endpoint is public, the list is shown to a person without an account, and
  **Start** leads to signing up. The person sees what there is before being asked to register.
- **Choosing.** The choice is saved on the server the same way the website saves it, so the website and the IDE show
  the same state.
- **Start.** A project opens its stages as today. A course without a project opens the next activity of the study
  plan, as in Stage 1, item 4.
- **UI.** The existing `CoursesPanel`, `CoursesGroup`, `HyperskillCourseCard` and the right-hand `CoursePanel` with the
  description and the **Start** / **Open** button are enough; no new screen is needed.
- **What the server gives.** Everything but the language and the level of a course, see "What the server offers".
  The language comes from the projects, as in Stage 1. There is no level: courses are listed by language only.
- **Projects on a free account** can be seen but not selected: they are marked Premium, and choosing one opens the
  pricing page.

### Stage 2 as implemented

What the server offers was counted on 2026-12-15 through the public API: 87 public courses and 320 projects, none of
the projects free. 71 courses have projects in a language the plugin knows (36 Python, 10 Java, 9 Kotlin,
8 JavaScript, 2 Go, 2 Shell, 2 SQL, 1 Unity, 1 C++); the other 16 are about math or AI tools, or have no projects yet.
A course lists 14 projects the IDE can open on average, 49 at most.

1. **The list.** The Hyperskill tab shows its courses in up to four tabs above the list, each with the number of its
   courses, so that a learner sees every kind without scrolling past the first one. Each tab keeps the order of the
   website, the most popular first (`ordering=rank`). The tabs are hidden when there is only one.
   - **Your courses**: the selected course or project and the courses opened before, as in Stage 1;
   - **For PyCharm**, named after the IDE: the courses whose language it opens;
   - **Need a plugin**: the courses the IDE could open after installing a plugin, e.g. Python in IntelliJ
     IDEA, marked as the dialog marks them, with a link that installs the plugin. Until 2026-12-15 this group was
     always empty: a course whose language the IDE had no support for counted as one it can't open, whatever plugin
     could add the support;
   - **Other JetBrains IDEs**: the courses this IDE can't open even with plugins, grouped by the IDE that opens them:
     Python in PyCharm, JavaScript in WebStorm, Go in GoLand, C++ in CLion, SQL in DataGrip, and Java,
     Kotlin, Scala and Shell in IntelliJ IDEA. The card says "Opens in CLion"; the course panel says "This course opens
     in CLion." and has **Get CLion**, which opens the IDE's download page, in place of **Start Learning**. The IDE
     for a language is in `JetBrainsIde`. A course whose language has no IDE there isn't listed.
     IntelliJ IDEA without a subscription (since 2025.3 one distribution, which disables `com.intellij.modules.ultimate`)
     opens neither JavaScript nor Go: Node.js is turned off there and the Go plugin is a paid one, so these courses are
     offered in WebStorm and GoLand, while Python and Scala need a plugin. A course whose language the IDE doesn't know
     still has its language name for the filter and the card, e.g. "C/C++"; until 2026-12-16 the language filter hid
     the courses for C++ and SQL in IntelliJ IDEA. Unity in Rider was listed until 2026-12-23, though the plugin
     never opened Unity projects there: C# support was off outside the internal mode, and it's removed now.

   The tab selected stays when the list is loaded again; a course started from the website or after the login
   selects its own tab.

   The card of a catalog course says how many of its projects the IDE can open. The list is read from the server each
   time the dialog loads its courses: one request for the courses and one for each 100 of their projects. If it can't
   be loaded, the tab shows what the learner has, as in Stage 1, and "Choose your course" with the website if there is
   nothing.
2. **The projects of a course** are listed under its description: the projects the IDE can open (`use_ide` and a
   language the plugin knows), in the order of the course.
   - A Premium account picks one, or "No project, learn the topics of the course", the default.
   - A free account sees them listed, with no choice, under "Building projects requires a Premium subscription.",
     whose **Premium** link opens the pricing page. The plugin reads the
     account's type from `GET api/subscriptions/current`: `freemium`, `mobile only` or no subscription is a free
     account. If the subscription can't be read, the learner may choose, and a rejection by the server opens the
     pricing page.
3. **Start Learning** on a catalog course, or with a project picked, saves the choice with
   `PUT api/profiles/{id}`: `{"id", "track_id"}`, plus `"project"` for a project. The server keeps the project the
   learner had in that course when none is sent. Then the next activity opens, as in Stage 1, item 4. Starting the
   course already selected saves nothing.
4. **Event:** `choose_course`, see [`PluginMetrics.md`](PluginMetrics.md).
5. **Before logging in** the dialog has two steps. The first is the Stage 1 page without its buttons: what Hyperskill
   Academy is, how it works, and that progress is kept in a free account created when the first course starts. The
   banner of that page has no background of its own, and the Hyperskill mascot waves on its right, see
   `HyperskillMascot`: it swings its arm twice every 3 seconds while the page is shown. It
   shows at once, while the courses load, and **Next** at the bottom right leads to it. The step with the courses has
   no button at the bottom, for any learner: the dialog closes with its cross or Esc. The tab of the Welcome screen has no first step: it has no buttons at the bottom. There the same catalog is listed,
   without **Your courses**, under a strip that says an account is
   needed to start a course, with **Create a Free Account** and **I Already Have an Account**. The projects are shown
   as for a free account. **Start Learning** opens the sign-up page, and the strip says the course starts as
   soon as the learner signs up or logs in. After the login the list is loaded again for the account, and the course
   starts by itself: the choice is saved and the next activity opens, as in item 3. The Stage 1 page with the banner
   is shown only when the catalog can't be loaded, e.g. offline.
6. **The course dialog opens by itself** once after the installation, for the learners the Stage 1 greeting was for:
   at once when the plugin is installed without a restart, or after the IDE has started and opened its projects when
   it needs a restart. It doesn't open over a modal dialog: before 2026.2, where the settings are a modal dialog, it
   opens when they are closed; since 2026.2 the settings are a window of their own, and it opens over them. If the
   learner closes it without starting a course, the Stage 1 notification offers it again. `course_dialog` tells it by
   `install`.

Not done in Stage 2:

- **A request from the website while the dialog is open.** If the learner clicks **Solve in IDE** on the website
  while the dialog that opened after the installation is still open, what happens isn't checked: the course may open
  only after the dialog is closed.
- **Levels.** A course has no level on the server, so the list is grouped by what the IDE can open only.
- **Free accounts with projects.** The server lets some free accounts choose a project
  (`FREEMIUM_STUDY_PLAN_WITH_PROJECT`); the plugin can't tell them apart and shows them the Premium note.

### Stage 3, later: a task before signing up

One task that opens and checks without an account, so the person tries the product before registering. It needs
content that can be checked locally or anonymous submissions, so it is a separate decision.

## Marketplace listing

The description has to change together with the entry: it promises what the entry does. Two lines below, marked
with `*`, are true only after Stage 2. Until then they read "Choose a course on hyperskill.org and open it in your
IDE".

> **Learn programming by building projects**
>
> Hyperskill is a project-based learning platform. Hyperskill Academy brings its courses in Python, Java, Kotlin,
> JavaScript and other languages into your IDE: you read a short theory topic, solve coding problems, and build an
> application stage by stage. You write the code yourself, and tests check it.
>
> **What you can do**
> - Choose a course that works in your IDE and start the first task right there. `*`
> - Check a solution in one click and see which tests failed.
> - Build a project stage by stage until you have a working application.
> - Stop and continue at any time: progress is saved in your Hyperskill account and is the same in the IDE and on the
>   website.
>
> **How to start**
> 1. Open **File | Hyperskill Academy | Browse Courses**, or the **Hyperskill Academy** tab on the Welcome screen.
> 2. Create a free account or log in.
> 3. Choose a course and click **Start**. `*`
>
> **Already learning on Hyperskill?** Click **Solve in IDE** on a coding task or a project stage on the website, and
> it opens in the IDE.
>
> *[What a free account includes.]* Building projects requires a Premium subscription.
>
> Questions and troubleshooting: see the guide in the Help Center.

What JetBrains Marketplace says about a listing
([Best practices for listing your plugin](https://plugins.jetbrains.com/docs/marketplace/best-practices-for-listing.html),
read on 2026-12-14):

- The first 40 characters of the description are the text of the plugin's card in search results. Today it is
  "Learn with Hyperskill right in your IDE".
- The description can be edited on the plugin page without uploading a new version.
- The "Getting started" section, screenshots (at least 1200 × 760, a GIF is allowed) and a video are set in the admin
  panel, not in `plugin.xml`.
- Tags work as search filters.
- Marketing adjectives and claims that cannot be verified are to be avoided.

## Measuring

Two tags exist already, so a baseline can be taken before any change:

- `utm_source=ide … utm_content=login` on the OAuth page opened from the IDE;
- `utm_source=plugin_ha` on **Get Started**.

The path to measure, and what records each step after Stage 1:

1. installations: Marketplace statistics;
2. the course dialog is opened: `course_dialog`, with `install`, `greeting` or `menu`;
3. an account is created from the IDE: `login` with `sign_up`, and the server's own date of the account;
4. a course or a project is chosen: the profile on the server; `choose_course` when the IDE saved it (Stage 2);
5. the first task is opened: `open_in_ide` with `source: course_dialog`, then `view`;
6. the first task is solved: the submission on the server.

The number to watch is the share of new installations that reach step 6.

## Open questions

Answered by the server's code: the endpoints, the profile field and the language, see "What the server offers".

- What a free account includes beyond topics: the Marketplace description needs one sentence about it.
- What the website shows a new person after **Get Started**: a diagnostic test or a survey comes before the first
  topic, and **Start Learning** sends those to the website.
