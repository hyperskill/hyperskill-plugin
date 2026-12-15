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
| `open_in_ide` | A request from the website to open a stage or a problem has been handled | `/projects/<id>/stages/<id>/implement`, `/projects/<id>`, `/learn/step/<id>` | `opened`, `canceled`, `failed` | `duration_ms`; `reason` for `failed` |
| `error`       | The plugin's code has thrown or logged an exception | `/ide`                                                  | The exception's class             | `location`: `class.method:line` of the plugin |

A check that gives no verdict on the solution (`unchecked`) is **not** sent as a submission: it used to count as a
wrong answer. Its `reason` is one of `UncheckedReason`:

| `reason`               | Meaning                                                                         |
|------------------------|---------------------------------------------------------------------------------|
| `no_sdk`               | No JDK, Python interpreter, Node.js, Go SDK, Rust toolchain or PHP interpreter  |
| `unsupported_sdk`      | The JDK isn't the version the course needs                                      |
| `project_not_imported` | Gradle, sbt or Cargo hasn't imported the project, or its dependencies are missing |
| `failed_to_launch`     | The tests couldn't be started                                                   |
| `no_tests_run`         | The tests started, but none of them reported a result                           |
| `canceled`             | The learner stopped the check                                                   |
| `no_local_check`       | The task can't be checked in the IDE                                            |
| `unknown`              | A check without a verdict that names no reason                                  |

`open_in_ide` failures carry only the kind: `plugins_required`, `not_supported` (e.g. an Android project) or `error`.
The message the learner saw is in the IDE log, never in the event: it can contain paths with the learner's name.
For the same reason an `error` event has no exception message. Each place of an error is sent once per IDE session,
and no more than 20 places a session.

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
