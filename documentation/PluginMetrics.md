# Plugin metrics: what the plugin reports to Hyperskill

The plugin sends two kinds of statistics to Hyperskill, only for a learner logged in to Hyperskill in the IDE:

- **frontend events** (`POST /api/frontend-events`): what happened, as the website's own events do;
- **time spent** (`POST /api/time-spent-events`): seconds spent on each step.

Both are queued in `hyperskill.xml` (`HyperskillMetricsService`) and sent every few minutes
(`HyperskillMetricsScheduler`). The queue waits while the learner is logged out and keeps at most 10 000 frontend
events. Submissions are not statistics: they are sent by the check itself and stored by the server on their own.

## Frontend events

Hyperskill stores every frontend event in ClickHouse, table `hyperskill.content`, with `platform = 'edutools'`.

| Event field           | ClickHouse column  | Notes                                                    |
|-----------------------|--------------------|----------------------------------------------------------|
| `action`              | `action`           | One of the actions below                                 |
| `route`               | `page`             | The website's page of the step, stage or project         |
| `target`              | `target`           | The outcome of a check or an opening; an exception class |
| `context`             | `frontend_context` | JSON; read it with `JSONExtract*`                        |
| `context.edutools_version` | `edutools_version` | The plugin's version, e.g. `2026.23-2026.3`         |
| `context.ide_version` | `ide_version`      | e.g. `IntelliJ IDEA 2026.3.1`                            |

| `action`      | Sent when                                         | `page`                                                    | `target`                          | `frontend_context` adds                       |
|---------------|---------------------------------------------------|-----------------------------------------------------------|-----------------------------------|-----------------------------------------------|
| `view`        | A task of a Hyperskill project is opened          | `/projects/<id>/stages/<id>/implement`, `/learn/step/<id>` | —                                 | —                                             |
| `check`       | A check the IDE runs itself (stages) has ended    | as `view`                                                 | `solved`, `failed`, `unchecked`   | `duration_ms`; `reason` for `unchecked`        |
| `open_in_ide` | A request to open a stage or a problem has been handled: from the website, or from **Start Learning** in the course dialog | `/projects/<id>/stages/<id>/implement`, `/projects/<id>`, `/learn/step/<id>` | `opened`, `canceled`, `failed` | `duration_ms`; `reason` for `failed`; `source`: `course_dialog` for **Start Learning**, none for the website |
| `project_setup` | The IDE has finished setting up a new project: the build is imported, the files are indexed | `/projects/<id>`, or `/ide` for a course without a project | `ready`, `failed` | `duration_ms`; `reason` for `failed` |
| `next`        | The learner has gone on from a task with **Next** | as `view`, the task they left                             | The status of that task: `solved`, `failed`, `unchecked` | `source`: `assistant` for the button in the AI assistant |
| `error`       | The plugin's code has thrown or logged an exception | `/ide`                                                  | The exception's class             | `location`: `class.method:line` of the plugin |
| `sdk_install` | An attempt to install a JDK or a Python interpreter the course needs has ended | `/projects/<id>`, or `/ide` for a course without a project | `installed`, `failed`, `canceled` | `sdk` (`jdk`, `python`), `sdk_version`, `duration_ms`; `reason` for `failed` |
| `login`       | The learner has logged in to Hyperskill from the IDE | `/ide`                                                  | Where the login was started       | `duration_ms`, `attempts`; `sign_up: true` after **Create a Free Account** |
| `course_dialog` | The course dialog has been opened               | `/ide`                                                    | `menu` (**File \| Hyperskill Academy \| Browse Courses**), `install` (the dialog opens by itself once after installation), `greeting` (the notification shown when that dialog was closed without starting a course) | — |
| `choose_course` | The learner has chosen a course, or a project of it, with **Start Learning** in the course dialog, and the choice has been saved or rejected | `/tracks/<id>` for a course, `/projects/<id>` for a project | `saved`, `premium_required` (a free account chose a project), `failed` | — |
| `assistant`   | The learner has done something in the AI assistant, or it has replied | as `view`; `/ide` when no task is open | What happened, see [The AI assistant](#the-ai-assistant) | Depends on the target |

A check that gives no verdict on the solution (`unchecked`) is **not** sent as a submission: it used to count as a
wrong answer. Its `reason` is one of `UncheckedReason`:

| `reason`               | Meaning                                                                         |
|------------------------|---------------------------------------------------------------------------------|
| `no_sdk`               | No JDK, Python interpreter, Node.js, Go SDK, Rust toolchain or PHP interpreter  |
| `unsupported_sdk`      | The JDK isn't the version the course needs                                      |
| `project_not_imported` | Gradle hasn't imported the project, or its dependencies are missing |
| `failed_to_launch`     | The tests couldn't be started                                                   |
| `no_tests_run`         | The tests started, but none of them reported a result                           |
| `canceled`             | The learner stopped the check                                                   |
| `no_local_check`       | The task can't be checked in the IDE                                            |
| `unknown`              | A check without a verdict that names no reason                                  |

`open_in_ide` failures carry only the kind: `plugins_required`, `not_supported` (e.g. an Android project) or `error`.
The message the learner saw is in the IDE log, never in the event: it can contain paths with the learner's name.
For the same reason an `error` event has no exception message. Each place of an error is sent once per IDE session,
and no more than 20 places a session.

`project_setup` is sent once, when a project has just been created, and not when it is opened again
(`ProjectSetupReport`). The plugin waits until the IDE has nothing left to configure, then asks what a check asks before it
runs the tests: is there an SDK, is the Gradle project imported. So `failed` has the `reason` of a `check`, from the table
above, and means the learner's first check would end with it. `duration_ms` runs from the opening of the project's window.

- A project closed before the setup ends sends nothing. Learners with `opened` in `open_in_ide` and no `project_setup` are
  the ones who left while they were waiting, apart from those who opened a project they had already.
- The packages of a Python or a JavaScript project are installed on their own, and the plugin doesn't wait for them:
  `ready` says nothing about `pip` and `npm`. Look at the `reason` of the first `check` instead.

`next` counts clicks, not solved tasks: `unchecked` and `failed` are problems the learner skipped. A stage has no **Next**
until it is solved, here or on the website. Theory has nothing to solve, so it is `unchecked` the first time it is left with
**Next**.

`sdk_install` is sent when the plugin installs an SDK by itself:

- a JDK, when a course needs a JDK version that isn't installed: while the project is created, and when a project is
  opened and its JDK is gone (`JdkAutoInstaller`);
- Python, when the learner picked "install Python" in the course dialog (Windows and macOS only, see
  `PyCourseProjectGenerator`).

| `reason`          | Meaning                                                                             |
|-------------------|-------------------------------------------------------------------------------------|
| `not_offered`     | The JDK feed has no build of the version the course needs                           |
| `download_failed` | Downloading or unpacking the JDK failed                                             |
| `register_failed` | The JDK was downloaded, but the IDE couldn't add it to its SDKs                     |
| `install_failed`  | The Python plugin's installer failed or was stopped: the plugin can't tell these apart, so Python has no `canceled` |

`canceled` for a JDK means the learner stopped the download, or closed the project while it was running.

`login` is sent when a login the learner started in this IDE session succeeds. Loading the saved account when the IDE
starts is not a login. Its `target` is the place of the last start (`AuthorizationPlace`):

| `target`              | The learner clicked "Log in"…                                                 |
|-----------------------|-------------------------------------------------------------------------------|
| `settings`            | in the plugin's settings                                                      |
| `widget`              | on the Hyperskill widget in the status bar                                    |
| `start_course_dialog` | in the dialog that opens a course                                             |
| `submissions_tab`     | on the Submissions tab                                                        |
| `check`               | after a check whose solution couldn't be sent: they weren't logged in        |
| `notification`        | in a notification, e.g. the one shown when the next task can't be loaded      |
| `website`             | nowhere: the website asked the IDE to open a task, and the IDE wasn't logged in |
| `unknown`             | anywhere else                                                                 |

`duration_ms` runs from the last start to the login: mostly the time in the browser, account creation included.
`attempts` counts the starts since the previous successful login, this one included: `2` means the learner left the
browser once and started again.

`sign_up` is set when the last start was **Create a Free Account** in the course dialog rather than **I Already Have an
Account**. It records what the learner clicked, not what happened on the website: both buttons open the same OAuth
page, marked `utm_content=signup` and `utm_content=login`, and a learner can log in to an old account from either.
Whether the account is new comes from the server, see `new_accounts` below.

`course_dialog` doesn't count the **Hyperskill Academy** tab of the Welcome screen, which is not a dialog. Like every
event, it waits in the queue until the learner logs in: a person who opens the dialog and never logs in is never
counted.

`choose_course` is sent only when **Start Learning** saves a choice: for a course of the catalog, or for a project picked
under the course's description. Starting the course the learner has already selected saves nothing and sends nothing.
A free account sees projects as Premium and can't pick one, so `premium_required` is expected only when the plugin
couldn't read the subscription. The choice itself is in the profile on the server, as if it was made on the website.

### The AI assistant

`assistant` is sent by the AI assistant (see `AiAssistant.md`), which the registry key `hyperskill.assistant.enabled`
can turn off. An event says only what happened: never the text of a message or of a reply, and never the learner's code.

| `target`              | Sent when                                                                    | `frontend_context` adds |
|-----------------------|------------------------------------------------------------------------------|-------------------------|
| `opened`              | The window of the assistant has been shown                                   | `source: first_start` when the plugin showed it by itself: once, in the first project with the assistant |
| `message`             | The learner has typed a message                                              | — |
| `reply`               | A reply of the assistant has been shown                                      | `reply`; `hint_level` for a hint; `agent`; `duration_ms` from the request to the whole reply, the check of the reply included; `reason: held_back` when the learner got a prepared reply or a line instead of the agent's reply |
| `held_back`           | The check of a reply for code has held a reply of the agent back; the agent is asked once more | `reply`; `hint_level` for a hint; `agent`; `reason`: `code_block` (a block of code it may not have), `gives_away` (the judge said it gives the solution away), `judge_failed` (the judge gave no verdict) |
| `failed`              | The agent has given no reply                                                 | `agent` when known; `reason`: `prepared_instead` (the learner got a prepared reply), `no_reply` (nothing at all) |
| `walkthrough_started` | The learner has agreed to go through the solution, so the task will be marked as solved with help | — |
| `solved_with_help`    | The check has passed after a walkthrough                                     | — |
| `question_answered`   | The learner has typed an answer to the question that the assistant asked after a solved task or on theory | — |
| `question_skipped`    | The learner has skipped that question                                        | — |

`reply` is what the assistant replied with: `explain_failure` (what the check said), `explain_error` (what an error
message means), `explain_task` (the task, the question or the theory in other words), `show_example`, `hint` (with
`hint_level` from 1 to 4), `answer` (to a typed message), `question` (a question that checks the learner) and
`walkthrough` (a step of going through the solution). `agent` is the command-line agent that wrote the reply:
`claude`, `codex`, `copilot` or `antigravity`, and `prepared` for the replies written by hand.

A typed answer to the question is also a `message`. `opened` is sent each time the window appears, so count learners
rather than events. Whether the learner's answer to the question was right is not sent: it is in the words of the reply
only.

## Events of the VS Code extension

The Hyperskill Academy extension for VS Code sends the steps of a learner with the same names, pages, targets and reasons,
and `platform = 'vscode'`: `login`, `open_in_ide`, `project_setup`, `view`, `check` and `next`. Its `edutools_version` is the
version of the extension, e.g. `0.0.5`, and `ide_version` is e.g. `Visual Studio Code 1.150.0`. The differences:

- the extension has no course dialog, so there is no `course_dialog` and `choose_course`, and `login` has no `target`;
- `project_setup` waits for the packages of Python and JavaScript projects, too;
- **Next** works on an unsolved stage, too, so `next` with `unchecked` or `failed` can be a stage;
- it sends nothing if the learner has turned off telemetry in VS Code, so its events count fewer learners than there are.
  The submissions of these learners are still stored.

A submission from VS Code has `platform = 'ide'`, like one from the plugin, and `ide_type = 'VSCode'`.

## Submissions from the IDE

Submissions sent from the IDE have `platform = 'ide'` in `hyperskill.content`. The server reads the plugin's version
from the submission's user agent, `Hyperskill Academy/version(2026.23-2026.3)/Windows 11/IU`:
`edutools_version = '2026.23'`, `ide_version = '2026.3'` (the IDE branch the plugin was built for).
Until the server learned the plugin's new name, both were empty for every submission of Hyperskill Academy.

## Queries

All queries are for ClickHouse (Superset database `ClickHouse PRODUCTION`). Superset's SQL tool refuses any query that
contains the letters `kill`, even inside a name.

### Checks without a verdict, by reason

```sql
SELECT toStartOfWeek(date) AS week,
       JSONExtractString(frontend_context, 'reason') AS reason,
       count() AS checks,
       uniqExact(user_id) AS learners
FROM hyperskill.content
WHERE platform = 'edutools' AND action = 'check' AND target = 'unchecked' AND date >= today() - 90
GROUP BY week, reason
ORDER BY week, checks DESC
```

### Share of learners whose checks never ran

```sql
SELECT toStartOfMonth(date) AS month,
       uniqExact(user_id) AS learners_checking,
       uniqExactIf(user_id, target = 'unchecked') AS learners_with_unchecked,
       round(learners_with_unchecked / learners_checking * 100, 1) AS percent
FROM hyperskill.content
WHERE platform = 'edutools' AND action = 'check' AND date >= today() - 180
GROUP BY month
ORDER BY month
```

### How long a check takes

```sql
SELECT target AS outcome,
       count() AS checks,
       quantile(0.5)(JSONExtractUInt(frontend_context, 'duration_ms')) / 1000 AS median_seconds,
       quantile(0.9)(JSONExtractUInt(frontend_context, 'duration_ms')) / 1000 AS p90_seconds
FROM hyperskill.content
WHERE platform = 'edutools' AND action = 'check' AND date >= today() - 30
GROUP BY outcome
```

### Opening from the website

```sql
SELECT toStartOfWeek(date) AS week,
       target AS outcome,
       JSONExtractString(frontend_context, 'reason') AS reason,
       count() AS requests,
       uniqExact(user_id) AS learners,
       quantile(0.5)(JSONExtractUInt(frontend_context, 'duration_ms')) / 1000 AS median_seconds
FROM hyperskill.content
WHERE platform = 'edutools' AND action = 'open_in_ide' AND date >= today() - 90
GROUP BY week, outcome, reason
ORDER BY week, requests DESC
```

### The plugin's errors

```sql
SELECT target AS exception,
       JSONExtractString(frontend_context, 'location') AS location,
       edutools_version,
       uniqExact(user_id) AS learners,
       count() AS sessions
FROM hyperskill.content
WHERE platform = 'edutools' AND action = 'error' AND date >= today() - 30
GROUP BY exception, location, edutools_version
ORDER BY learners DESC
LIMIT 50
```

### Installing a JDK or Python

```sql
SELECT toStartOfWeek(date) AS week,
       JSONExtractString(frontend_context, 'sdk') AS sdk,
       target AS outcome,
       JSONExtractString(frontend_context, 'reason') AS reason,
       count() AS attempts,
       uniqExact(user_id) AS learners,
       quantile(0.5)(JSONExtractUInt(frontend_context, 'duration_ms')) / 1000 AS median_seconds
FROM hyperskill.content
WHERE platform = 'edutools' AND action = 'sdk_install' AND date >= today() - 90
GROUP BY week, sdk, outcome, reason
ORDER BY week, attempts DESC
```

### Plugin versions in use

```sql
SELECT splitByChar('-', edutools_version)[1] AS plugin_version,
       uniqExact(user_id) AS learners
FROM hyperskill.content
WHERE platform = 'edutools' AND date >= today() - 7 AND edutools_version != ''
GROUP BY plugin_version
ORDER BY learners DESC
```

### Time from the first task opened in the plugin to the first solved one

New learners of a month: their first event from the IDE was in that month, after six months without one.
Only those whose first event was a `view` are timed: the others started with a submission.

```sql
WITH learners AS (
  SELECT user_id,
         min(dt) AS first_seen,
         minIf(dt, platform = 'edutools') AS first_view,
         minIf(dt, platform = 'ide' AND action = 'completed_submission') AS first_solved
  FROM hyperskill.content
  WHERE date >= toStartOfMonth(today()) - INTERVAL 9 MONTH AND platform IN ('edutools', 'ide')
  GROUP BY user_id
  HAVING first_seen >= toStartOfMonth(today()) - INTERVAL 3 MONTH
)
SELECT toStartOfMonth(first_seen) AS cohort,
       countIf(first_view = first_seen) AS started_with_view,
       countIf(first_view = first_seen AND first_solved > first_view) AS solved,
       countIf(first_view = first_seen AND first_solved > first_view AND first_solved <= first_view + INTERVAL 1 HOUR) AS solved_within_hour,
       countIf(first_view = first_seen AND first_solved > first_view AND first_solved <= first_view + INTERVAL 1 DAY) AS solved_within_day,
       quantileIf(0.5)(dateDiff('minute', first_view, first_solved), first_view = first_seen AND first_solved > first_view) AS median_minutes
FROM learners
GROUP BY cohort
ORDER BY cohort
```

### How fast learners update the plugin

For each version: the first day at least 3 learners used it, the first day it was the version of half of the learners
active that day, and the most it ever had. A learner counts with the last version they used that day.

```sql
WITH daily AS (
  SELECT date, user_id, argMax(splitByChar('-', edutools_version)[1], dt) AS version
  FROM hyperskill.content
  WHERE platform = 'edutools' AND date >= today() - 180 AND edutools_version != ''
  GROUP BY date, user_id
),
shares AS (
  SELECT date, version, count() AS learners, learners / sum(learners) OVER (PARTITION BY date) AS share
  FROM daily
  GROUP BY date, version
)
SELECT version,
       minIf(date, learners >= 3) AS first_used,
       nullIf(minIf(date, share >= 0.5), toDate(0)) AS half_of_learners,
       dateDiff('day', first_used, half_of_learners) AS days_to_half,
       round(max(share) * 100) AS peak_percent
FROM shares
GROUP BY version
HAVING max(learners) >= 10
ORDER BY first_used
```

From 2026.14 to 2026.23 a release reached half of the active learners in 3 to 7 days. Only 2026.20 and 2026.21 got
past 80%; the others peaked at 52–72%, because the next release came first. In mid-December 2026.21 was still the
version of 91 learners, two months after its release. Versions older than the window show the window's first day as
`first_used`.

### From logging in to the first solved task

A login through the plugin leaves an OAuth access token on the server. ClickHouse reads the server's database through
`hyperskill_mariadb`, so one query follows a learner from the login to what they did in the IDE.

- The plugin's OAuth application is `Hyperskill Plugin`, id 91. Id 85 is `JetBrains Academy Plugin`, id 1 the old
  `JetBrains IDE`; the view `hyperskill.user_has_ide_token` still reads only id 1.
- A login is a token issued for an authorization code: `source_refresh_token_id IS NULL`. Refreshed tokens have it set.
  The table keeps every token since the application was created on 2025-07-15.
- Each learner is counted in the month of their first login through the plugin. `new_accounts` are those who created
  their Hyperskill account at most a day before it, most of them on the way to logging in.
- The next steps count learners who did it in the 7 days after that login.

```sql
WITH cohort AS (
  SELECT t.user_id AS user_id, t.logged_in_at AS logged_in_at,
         u.date_joined >= t.logged_in_at - INTERVAL 1 DAY AS new_account
  FROM (
    SELECT assumeNotNull(user_id) AS user_id, min(created) AS logged_in_at
    FROM hyperskill_mariadb.oauth2_provider_accesstoken
    WHERE application_id = 91 AND source_refresh_token_id IS NULL AND user_id IS NOT NULL
    GROUP BY user_id
  ) AS t
  LEFT JOIN (
    SELECT id, date_joined FROM hyperskill_mariadb.users_stepikuser
    WHERE date_joined >= toStartOfMonth(today()) - INTERVAL 7 MONTH
  ) AS u ON u.id = t.user_id
  WHERE t.logged_in_at >= toStartOfMonth(today()) - INTERVAL 6 MONTH
),
learners AS (
  SELECT c.user_id AS user_id, any(c.logged_in_at) AS logged_in_at, any(c.new_account) AS new_account,
         maxIf(e.platform = 'edutools' AND e.action = 'view', e.dt BETWEEN c.logged_in_at AND c.logged_in_at + INTERVAL 7 DAY) AS opened,
         maxIf(e.platform = 'ide' AND e.action IN ('completed_submission', 'failed_submission', 'rejected_submission'), e.dt BETWEEN c.logged_in_at AND c.logged_in_at + INTERVAL 7 DAY) AS submitted,
         maxIf(e.platform = 'ide' AND e.action = 'completed_submission', e.dt BETWEEN c.logged_in_at AND c.logged_in_at + INTERVAL 7 DAY) AS solved
  FROM cohort AS c
  LEFT JOIN (
    SELECT user_id, dt, platform, action FROM hyperskill.content
    WHERE date >= toStartOfMonth(today()) - INTERVAL 6 MONTH AND platform IN ('edutools', 'ide')
      AND user_id IN (SELECT user_id FROM cohort)
  ) AS e ON e.user_id = c.user_id
  GROUP BY c.user_id
)
SELECT toStartOfMonth(logged_in_at) AS month,
       count() AS logged_in,
       countIf(new_account) AS new_accounts,
       countIf(opened) AS opened_a_task,
       countIf(submitted) AS submitted,
       countIf(solved) AS solved
FROM learners
GROUP BY month
ORDER BY month
```

ClickHouse 23.12 takes only equalities in `JOIN ... ON`, so the 7 days are checked inside `maxIf`.

The server sees nothing before the login. Someone who installs the plugin and never logs in leaves no trace in these
tables: the plugin's own events wait for a login, too. [Marketplace downloads](#marketplace-downloads) give the only
count from before it.

### The way of a learner, step by step

How far learners get, in the plugin and in VS Code. A learner starts with their first `login` or `open_in_ide` in the 30 days
that ended a week ago, whether they are new or not, and each next column counts those who also did the step within 7 days.
The last week is left out as a start: its learners haven't had their 7 days yet.

```sql
WITH events AS (
  SELECT user_id, dt, action, target,
         multiIf(platform = 'vscode' OR (platform = 'ide' AND ide_type = 'VSCode'), 'VS Code', 'JetBrains') AS client
  FROM hyperskill.content
  WHERE date >= today() - 37
    AND (platform IN ('edutools', 'vscode') AND action IN ('login', 'open_in_ide', 'project_setup', 'view', 'check', 'next')
         OR platform = 'ide' AND action IN ('completed_submission', 'failed_submission', 'rejected_submission'))
),
starts AS (
  SELECT user_id, client, min(dt) AS started_at
  FROM events
  WHERE action IN ('login', 'open_in_ide')
  GROUP BY user_id, client
  HAVING started_at < today() - 7
),
learners AS (
  SELECT s.client AS client, s.user_id AS user_id,
         maxIf(e.action = 'open_in_ide' AND e.target = 'opened', e.dt BETWEEN s.started_at AND s.started_at + INTERVAL 7 DAY) AS opened,
         maxIf(e.action = 'project_setup', e.dt BETWEEN s.started_at AND s.started_at + INTERVAL 7 DAY) AS set_up,
         maxIf(e.action = 'project_setup' AND e.target = 'ready', e.dt BETWEEN s.started_at AND s.started_at + INTERVAL 7 DAY) AS ready,
         maxIf(e.action = 'view', e.dt BETWEEN s.started_at AND s.started_at + INTERVAL 7 DAY) AS saw_task,
         maxIf(e.action IN ('check', 'completed_submission', 'failed_submission', 'rejected_submission'), e.dt BETWEEN s.started_at AND s.started_at + INTERVAL 7 DAY) AS checked,
         maxIf(e.action = 'completed_submission' OR (e.action = 'check' AND e.target = 'solved'), e.dt BETWEEN s.started_at AND s.started_at + INTERVAL 7 DAY) AS solved,
         maxIf(e.action = 'next' AND e.target = 'solved', e.dt BETWEEN s.started_at AND s.started_at + INTERVAL 7 DAY) AS went_on
  FROM starts AS s
  INNER JOIN events AS e ON e.user_id = s.user_id AND e.client = s.client
  GROUP BY s.client, s.user_id
)
SELECT client,
       count() AS started,
       countIf(opened) AS opened_a_link,
       countIf(set_up) AS new_project_set_up,
       countIf(ready) AS new_project_ready,
       countIf(saw_task) AS saw_a_task,
       countIf(checked) AS checked,
       countIf(solved) AS solved,
       countIf(went_on) AS went_on_after_solving
FROM learners
GROUP BY client
```

- `project_setup` and `next` are new: the plugin 2026.23 and the extension 0.0.4 don't send them, and the extension 0.0.4
  sends no events at all. While learners use such versions, these columns are too low; filter by `edutools_version` in the
  first `SELECT` to leave them out.
- The setup is not a step every learner takes: one who opens a project again skips it. Compare `new_project_ready` with
  `new_project_set_up`, not with `opened_a_link`.
- The query has not run on real data yet.

Why new projects were not ready:

```sql
SELECT platform,
       JSONExtractString(frontend_context, 'reason') AS reason,
       count() AS projects,
       uniqExact(user_id) AS learners,
       quantile(0.5)(JSONExtractUInt(frontend_context, 'duration_ms')) / 1000 AS median_seconds
FROM hyperskill.content
WHERE platform IN ('edutools', 'vscode') AND action = 'project_setup' AND date >= today() - 30
GROUP BY platform, reason
ORDER BY platform, projects DESC
```

An empty `reason` is a project that was ready.

### Where logins start and how long they take

From the `login` event. `new_accounts` are learners whose Hyperskill account was created in the same 30 days.

```sql
SELECT target AS place,
       count() AS logins,
       uniqExact(user_id) AS learners,
       uniqExactIf(user_id, user_id IN (
         SELECT id FROM hyperskill_mariadb.users_stepikuser WHERE date_joined >= today() - 30
       )) AS new_accounts,
       countIf(JSONExtractUInt(frontend_context, 'attempts') > 1) AS after_a_retry,
       quantile(0.5)(JSONExtractUInt(frontend_context, 'duration_ms')) / 1000 AS median_seconds,
       quantile(0.9)(JSONExtractUInt(frontend_context, 'duration_ms')) / 1000 AS p90_seconds
FROM hyperskill.content
WHERE platform = 'edutools' AND action = 'login' AND date >= today() - 30
GROUP BY place
ORDER BY logins DESC
```

### The stage where learners leave a project

A learner has left when the IDE has seen nothing from them for 14 days and they haven't completed the project of
the last stage they worked on. That stage is the last one they opened (`view`) or sent a solution to. `reached` counts
everyone who worked on the stage in the window, `left_after_solving_it` those who solved the stage and never opened
the next one. Stage and project names come from the server's database.

```sql
WITH events AS (
  SELECT user_id, dt, action,
         if(platform = 'ide', stage_id, toInt32OrZero(extract(page, '^/projects/\\d+/stages/(\\d+)/'))) AS stage,
         if(platform = 'ide', project_id, toInt32OrZero(extract(page, '^/projects/(\\d+)/'))) AS project
  FROM hyperskill.content
  WHERE date >= today() - 120 AND platform IN ('edutools', 'ide')
),
learners AS (
  SELECT user_id,
         max(dt) AS last_seen,
         argMaxIf(stage, dt, stage > 0) AS last_stage,
         argMaxIf(project, dt, stage > 0) AS last_project,
         groupUniqArrayIf(stage, action = 'completed_stage' AND stage > 0) AS completed_stages,
         groupUniqArrayIf(project, action = 'completed_project' AND project > 0) AS completed_projects,
         groupUniqArrayIf(stage, stage > 0) AS stages
  FROM events
  GROUP BY user_id
  HAVING length(stages) > 0
),
per_stage AS (
  SELECT stage,
         count() AS reached,
         countIf(last_stage = stage AND last_seen < today() - 14 AND NOT has(completed_projects, last_project)) AS left_here,
         countIf(last_stage = stage AND last_seen < today() - 14 AND NOT has(completed_projects, last_project)
                 AND has(completed_stages, stage)) AS left_after_solving_it
  FROM learners ARRAY JOIN stages AS stage
  GROUP BY stage
)
SELECT p.title AS project, s.`order` AS stage_number, s.title AS stage_title,
       ps.reached AS reached, ps.left_here AS left_here, ps.left_after_solving_it AS left_after_solving_it,
       round(ps.left_here / ps.reached * 100) AS left_percent
FROM per_stage AS ps
LEFT JOIN (SELECT id, project_id, `order`, title FROM hyperskill_mariadb.stages_stage) AS s ON s.id = ps.stage
LEFT JOIN (SELECT id, title FROM hyperskill_mariadb.projects_project) AS p ON p.id = s.project_id
WHERE ps.reached >= 30
ORDER BY left_percent DESC, reached DESC
```

In mid-December 2026, over 120 days, 1,316 learners had left: 722 at stage 1, 240 at stage 2, 179 at stage 3 and
175 later. 190 of those who left at stage 1 had solved it and never opened stage 2. The first stage of Web Quiz
Engine with Java lost 36% of the 77 learners who reached it, Minesweeper (Kotlin) 35% of 34, Password Hacker with
Python 29% of 52. Leaving the IDE is not leaving Hyperskill: a learner may go on with topics on the website.

### The AI assistant: how far learners go with it

Not run yet: no learner has the assistant. Learners who used the assistant in the last 30 days, and how many of them
typed a message, got a hint, went through a solution and answered or skipped the question:

```sql
SELECT uniqExact(user_id) AS learners,
       uniqExactIf(user_id, target = 'message') AS typed,
       uniqExactIf(user_id, target = 'reply' AND JSONExtractString(frontend_context, 'reply') = 'hint') AS got_a_hint,
       uniqExactIf(user_id, target = 'walkthrough_started') AS walkthrough,
       uniqExactIf(user_id, target = 'solved_with_help') AS solved_with_help,
       uniqExactIf(user_id, target = 'question_answered') AS answered_the_question,
       uniqExactIf(user_id, target = 'question_skipped') AS skipped_the_question
FROM hyperskill.content
WHERE platform = 'edutools' AND action = 'assistant' AND date >= today() - 30
```

The highest hint a learner got on a stage, and how many of these stages were solved after the first reply of the
assistant there. `0` is a stage where the learner talked to the assistant without a hint. Only stages: their checks run
in the IDE, while a problem of a topic is checked by the server and its result is a submission.

```sql
WITH helped AS (
  SELECT user_id, page,
         max(JSONExtractUInt(frontend_context, 'hint_level')) AS highest_hint,
         min(dt) AS first_reply
  FROM hyperskill.content
  WHERE platform = 'edutools' AND action = 'assistant' AND target = 'reply'
    AND page LIKE '/projects/%' AND date >= today() - 30
  GROUP BY user_id, page
),
solved AS (
  SELECT user_id, page, min(dt) AS solved_at
  FROM hyperskill.content
  WHERE platform = 'edutools' AND action = 'check' AND target = 'solved' AND date >= today() - 30
  GROUP BY user_id, page
)
SELECT h.highest_hint AS highest_hint,
       count() AS stages,
       countIf(s.solved_at > h.first_reply) AS solved_after
FROM helped AS h
LEFT JOIN solved AS s USING (user_id, page)
GROUP BY highest_hint
ORDER BY highest_hint
```

Reply time by agent and kind of reply:

```sql
SELECT JSONExtractString(frontend_context, 'agent') AS agent,
       JSONExtractString(frontend_context, 'reply') AS reply,
       count() AS replies,
       quantile(0.5)(JSONExtractUInt(frontend_context, 'duration_ms')) / 1000 AS median_seconds,
       quantile(0.9)(JSONExtractUInt(frontend_context, 'duration_ms')) / 1000 AS p90_seconds
FROM hyperskill.content
WHERE platform = 'edutools' AND action = 'assistant' AND target = 'reply' AND date >= today() - 30
GROUP BY agent, reply
ORDER BY replies DESC
```

## Marketplace downloads

The Analytics tab of the plugin's page on JetBrains Marketplace (plugin 28001, `org.hyperskill.academy`; the vendor
sees it on the plugin's edit page) counts downloads by month in two ways:

- all downloads: every install and every update;
- unique downloads (the "Unique downloads only" switch): one per IDE a month, by the IDE's user ID, whether it
  installed the plugin or updated it.

Neither tells a new install from an update, and neither knows the Hyperskill account. The page reads them from
`/statistic/downloads-count/month` and `/statistic/downloads-unique/month`, but a plain request with the vendor's
cookies got 403, so a script can't fetch them yet. The public `/api/plugins/28001/updates` gives only each version's
total.

The learners and first logins below come from ClickHouse: learners with any event from the IDE that month, and
learners whose first login through the plugin's OAuth application was that month (see
[From logging in to the first solved task](#from-logging-in-to-the-first-solved-task)).

| Month               | All downloads | Unique downloads | Learners in the IDE | First logins |
|---------------------|--------------:|-----------------:|--------------------:|-------------:|
| 2025-12             | 4,273         | 2,731            | 2,228               | 492          |
| 2026-01             | 4,348         | 3,244            | 2,206               | 375          |
| 2026-02             | 3,060         | 2,383            | 2,023               | 350          |
| 2026-03             | 5,446         | 3,529            | 1,931               | 351          |
| 2026-04             | 5,055         | 3,432            | 1,590               | 360          |
| 2026-05             | 4,630         | 3,058            | 1,562               | 294          |
| 2026-06             | 3,167         | 2,332            | 1,555               | 250          |
| 2026-07             | 5,507         | 2,966            | 1,553               | 257          |
| 2026-08             | 6,451         | 3,129            | 1,512               | 314          |
| 2026-09             | 5,237         | 3,200            | 1,571               | 356          |
| 2026-10             | 4,205         | 2,844            | 1,487               | 323          |
| 2026-11             | 4,342         | 2,426            | 1,166               | 225          |
| 2026-12 (to the 15th) | 2,341       | 1,646            | 706                 | 100          |

- From April to November there were 1.9–2.2 unique downloads a month for every learner who used the plugin; June
  had 1.5, its only release came on the 26th. The extra IDE may belong to a learner who stopped (an IDE keeps
  downloading updates), be a learner's second IDE, or have never logged in. These numbers can't tell which.
- From January to November first logins were 9–15% of the unique downloads.
- All downloads follow the number of releases: August had three and the most downloads, 6,451, while its 3,129
  unique downloads were close to other months.
- The plugin's downloads start in November 2025. The first logins of December 2025 probably include learners of the
  JetBrains Academy plugin who logged in again after moving to this one.

To count the installs that never log in, the plugin would have to report its first start before a login. It doesn't:
every event waits for a login.

```sql
WITH first_login AS (
  SELECT user_id, min(created) AS first_at
  FROM hyperskill_mariadb.oauth2_provider_accesstoken
  WHERE application_id = 91 AND source_refresh_token_id IS NULL
  GROUP BY user_id
),
logins AS (
  SELECT toStartOfMonth(first_at) AS month, count() AS first_logins
  FROM first_login GROUP BY month
),
active AS (
  SELECT toStartOfMonth(date) AS month, uniqExact(user_id) AS learners_in_ide
  FROM hyperskill.content
  WHERE date >= toStartOfMonth(today()) - INTERVAL 12 MONTH AND platform IN ('edutools', 'ide')
  GROUP BY month
)
SELECT a.month, a.learners_in_ide, l.first_logins
FROM active AS a LEFT JOIN logins AS l ON l.month = a.month
ORDER BY a.month
```
