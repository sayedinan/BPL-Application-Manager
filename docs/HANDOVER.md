# Handover

Updated 2026-12-01. Branch `refactor/clean-code`, started from `db_change`.
The branch is on GitHub (`origin`). It has not been merged into `db_change` or
`master`.

New here? Read the [README](../README.md), then the
[learning guide](LEARNING-GUIDE.md).

## The work in progress

Cleaning the code in stages without intended behaviour changes:
[design](superpowers/specs/2026-12-01-clean-code-refactor-design.md),
[stage 1 plan](superpowers/plans/2026-12-01-clean-code-stage-1.md).

| Stage | State |
|---|---|
| 1. Safety net and handover basics | Done, accepted by the owner |
| 2. Backend, one package at a time | Done. Each batch was independently reviewed. Plans: [2A](superpowers/plans/2026-12-01-clean-code-stage-2a.md), [2B-1](superpowers/plans/2026-12-01-clean-code-stage-2b1.md), [2B-2](superpowers/plans/2026-12-01-clean-code-stage-2b2.md), [2B-3](superpowers/plans/2026-12-01-clean-code-stage-2b3.md). [Coverage](refactor/baseline.md#after-stage-2b-3-2026-12-02-end-of-the-backend) |
| 3. Frontend, one page at a time | Done; the last batch (3E) is waiting for its review. [Coverage](refactor/baseline.md#after-stage-3-the-frontend-2026-12-02), [walkthrough](refactor/walkthrough.md#after-the-refactor-2026-12-02) |
| 4. Final check, including a real beginner following the guides | Not started |

No behaviour change is intended. Stage 2A restructured backend code under tests;
see [coverage before and after](refactor/baseline.md#after-stage-2a-2026-12-01).

## Done in stage 1

- [Baseline](refactor/baseline.md): tests, builds, coverage, Docker image builds.
- [Walkthrough](refactor/walkthrough.md) of the screens on an empty database.
- README, [architecture](ARCHITECTURE.md), [decisions](DECISIONS.md), learning
  guide, this note, corrected folder READMEs, status lines on older documents.
- Coverage tools: JaCoCo and `npm run test:coverage`.
- Formatting applied and checked in `.gitlab-ci.yml` ([commands](../README.md#formatting)).
  Branches made before the formatting commits will have conflicts.

## Known problems

See [refactor/FOUND-BUGS.md](refactor/FOUND-BUGS.md). Look first at:

- As of 2026-12-02, all recorded bugs are fixed except four that need the owner's decision:
  **#3** (the health check reports `DOWN` when mail is not configured), **#13** (days with 23 or 25
  hours get 24 bars; changes the response shape), **#20** (one temporary password at a time, no reset
  screen) and **#25** (the password must be typed again to save an application). #27 is not a bug.
- The fixes of #1, #2, #6, #7, #9-#12, #14-#19, #24, #26, #28-#30 are deployed to staging (below).

## Open security item

`caddy_certs/server.key` is **tracked in Git**, although the folder is in
`.gitignore`. `.gitlab-ci.yml` has a note to rotate the key and deal with it in
history, and lets the secret scan fail until then. Whether the key is real,
still in use or already replaced is **not known**. If it is real and in use,
replace it first. Deleting the file does not remove it from past commits.
Changing Git history needs the owner's decision.

## Staging deployment, 2026-12-02 (backend and frontend, all bug fixes)

Commit `7f69d51` replaced `ac0baf7`. Both the backend and the frontend changed; no schema change.

- **Before:** rollback tags `rollback-ac0baf7` on the backend and frontend images; the database
  was backed up with SQLite's online backup to `predeploy-ac0baf7.db` (integrity check ok, in
  the backup volume and in `~/inan/backups`).
- **Options:** frontend only (not enough: backend bugs were fixed too) or both. Chose both, with
  `docker compose up -d` after a successful build.
- **Checked:** health 200 within about 25 seconds; `/` and `/login` 200; `/api/v1/auth/me` 401
  without sign-in; no errors in the backend log for 3 minutes; other apps on the server untouched.
  In a browser (view-only, as the test account): dashboard, applications, logs and users pages
  loaded with no console errors and no failed requests.
- **Not checked:** start, stop, saving, maintenance windows (bug 10), email and SMS.
- **To roll back:** check out `ac0baf7`, tag the `rollback-ac0baf7` images as `latest`, run
  `docker compose up -d --no-build`. Do not restore the database.

## Staging deployment, 2026-12-02 (frontend, third time: the fixes for bugs #22 and #23)

Commit `ac0baf7` replaced `df682bf`, again only the frontend container, with
`watchtower-frontend:rollback-df682bf` kept. Healthy after 50 seconds; `/`, `/login` and
the health address answered 200; backend not restarted, no errors. In a browser (looking
only; Test Connection was not pressed, because it would contact a real server): Edit
shows the application's own values and asks for a connection test first, the next New form
is empty, the group dialog opens, the Dashboard and sign-out work. The late-answer cases
themselves are covered by unit tests, because the server answers too fast to click them.
To roll back: retag `rollback-df682bf` as `latest` and run
`docker compose up -d --no-deps frontend` in the repository folder on the server.

## Staging deployment, 2026-12-02 (frontend, second time: the fix for bug #21)

Commit `df682bf` replaced `d561803`, again only the frontend container, with
`watchtower-frontend:rollback-d561803` kept. Healthy after 50 seconds; `/`, `/login`
and the health address answered 200; backend not restarted, no errors. In a browser
(looking only): Edit shows the application's own values, with the password and
fingerprint boxes empty and Save disabled until a connection test; after Cancel the next
"New Application" form is empty; the Dashboard works; sign-out works. The race itself
(pressing Edit on two applications at once) cannot be clicked on the live site, because
the server answers within milliseconds and the open form covers the buttons; the unit tests
control the timing and cover it. To roll back: retag `rollback-d561803` as `latest` and
run `docker compose up -d --no-deps frontend`.

## Staging deployment, 2026-12-02 (frontend)

Commit `d561803` (the whole frontend cleanup, plus comment fixes in the backend) is on
staging. **Only the frontend container was replaced.** The backend, database and Caddy
were left running, because the backend's code had not changed since `92b9cd7` (only
comments) and no deploy file, migration or dependency changed.

- **Options considered:** deploy everything (needless backend restart of about 40
  seconds, dropping live connections, for no change in behaviour); deploy only the
  frontend (chosen: smallest change, nothing else touched, easy to undo); wait (no
  reason to).
- **Checked:** the frontend was healthy after 43 seconds; `/`, `/login` and the health
  address answered 200; requests without sign-in gave 401 and without the CSRF header
  403; the backend container kept running and logged no errors. In a browser, signed
  in as Sys.Admin and only looking: Dashboard (filters, search), the application
  page of the monitored and the unmonitored application, graphs for response time, CPU,
  memory and disk, the 7-day and Live ranges, the maintenance, health-settings, group,
  edit and delete dialogs (all closed without saving), Applications, Users, Logs
  (audit search, an application log), narrow screens (390 px), sign-out. A failed
  sign-in attempt appeared in the open audit log at once (total 1024 to 1025).
- **Not checked:** start, stop, saving anything, email and SMS, other roles. The
  application log of the monitored application delivered no new lines in 70 seconds
  (the application wrote none); the page did subscribe to its topic and the backend
  started its log poller.
- **To roll back the frontend:** `docker tag watchtower-frontend:rollback-92b9cd7
  watchtower-frontend:latest`, then `docker compose up -d --no-deps frontend` in the
  repository folder on the server, and check `/login`. The database was not touched.

## Staging deployment, 2026-12-02

Commit `92b9cd7` (the whole backend cleanup) replaced `df0b921`. Only the backend
container changed.

- **Checked:** healthy after 37 seconds; front page and `/login` answered 200;
  requests without sign-in or without the CSRF header were refused; database check
  ok with unchanged row counts in the four tables counted. In a browser, signed in
  as a Sys.Admin: dashboard, logs, applications, one application's page and users
  loaded with no failed requests; the audit log updated live; one live application
  log delivered messages; sign-out worked. No backend errors or warnings in the
  15 minutes checked afterwards.
- **Not checked:** start, stop, saving anything, email and SMS, other roles.
- **Seen in the browser console:** a "WebSocket is closed before the connection is
  established" warning on the Logs page (live updates still worked) and a closed
  WebSocket error at sign-out. Not compared with the version before.
- **To roll back:** check out `df0b921` on the server, tag the `rollback-df0b921`
  images as `latest`, run `docker compose up -d --no-build`. No schema change, so
  do not restore the database. A verified backup `predeploy-df0b921.db` is in the
  backup volume and on the server outside Docker. Rollback is untested.

## Staging deployment, 2026-12-01

Commit `df0b921` of this branch replaced `db_change` at `762ae40` on staging.

- **Checked:** images built; health `UP`; front page and `/login` answered 200;
  requests without sign-in were refused; a change request without the CSRF
  header was refused; no backend errors, status changes or failed notifications
  in the first minutes; database check ok with unchanged row counts in the four
  tables counted; the login page loaded in a browser.
- **Not checked:** anything after sign-in, real start and stop, email and SMS.
- **Seen during the restart:** a few 502 responses for about 11 seconds.
- **Before the switch:** the running images were tagged `rollback-762ae40`, and a
  database backup `predeploy-762ae40.db` passed its integrity check. It is in the
  backup volume, with a second copy on the server outside Docker.
- **To roll back:** switch the server checkout to `db_change`, tag the
  `rollback-762ae40` images as `latest`, run `docker compose up -d --no-build`,
  and check health. The branch has no schema change, so do not restore the
  database for a rollback; restoring would lose newer data.

## Not verified

- Anything that needs a target server: connection test, start, stop, logs,
  health panels, maintenance, groups, assignments, live status.
- Email and SMS delivery.
- Restoring a backup, and rolling back a deployment.
- The GitLab pipeline with these changes. `origin` is on GitHub and has no
  workflow there, so pushes to GitHub run no checks.
- Coverage is still low in `application`, `health` and most of the frontend. Add
  tests before changing them.
- No beginner has tried the guides yet.

## Do not

- Run `docker compose up` or `down` on a computer with real data unless you mean
  to deploy, and never remove the data volumes.
- Edit a database migration that has run.
- Change the production `SSH_CIPHER_KEY`. Saved SSH passwords **and health API
  keys** depend on it; a wrong key can mark applications offline and send alerts
  ([README, Deploy](../README.md#deploy)).
- Call `AuditWriter` inside a write transaction.
- Add a real server, email address or phone number to a local or test setup.

## Next

On 2026-12-01 the owner asked for the remaining stages to be done in order,
without a review after each, stopping only when a decision is needed.

1. The owner looks over staging; Claude has viewed the main pages.
2. Stage 4, the final check. Stages 1 to 3 are done and every batch was reviewed.
   Staging's frontend has the fixes for found bugs #21, #22 and #23 (see the
   deployment notes above; the backend still runs `92b9cd7`, whose code is the same apart from
   comments). What is left: the small review items below, and a real beginner
   following the guides, which Claude cannot do.

## Small review items still open

Left for the final check. None needs a change in how the app behaves.

- From 2B-1: `GlobalExceptionHandler` says two answers differ, but
  `ApplicationController` also sends an empty 403 and 409. The `SshConnection`
  comment should say that every **sign-in** needs an expected fingerprint. The
  alert comments in `StatusPollingOrchestrator` and `FlapDetector` leave out some
  cases. `websocket/package-info.java` is out of date. `BrowserClosedLogout`
  leaves out other ways a session ends.
- Tests from 2B-1: the maintenance audit-failure test does not check that the
  audit write was attempted; the 60-second flap gap and the 120-second logout
  delay are not tested at their limits; the SSH hang test could fail on a very
  slow machine.
- From stage 1: done on 2026-12-02 (the settings table in the README, step 9 of start
  and stop in the architecture note, `run.sh` and `run.bat`). Still open: whether
  the README sentence about tests refusing a missing `SSH_CIPHER_KEY` should say
  that the app also refuses a key shorter than 32 characters.
- From 2A: one live-feed test waits a fixed 400 ms.
- From 3D: no test for a stale history answer when the source is switched
  quickly; `arrangeApplications` has no unit test of its own; `rows` is returned
  but unused; the "scroll the page caused itself" test depends on frozen time;
  the Dashboard health test does not pin the lower bound of its 10-second poll;
  three different types are all called `ApplicationSummary`.
- From 3C: the history refresh for ranges up to one hour (30 s) is never used;
  `MetricHistory`'s own 1-day refresh is not tested; `OpenMetrics` could live in
  `MetricHistory.tsx`; `HealthCards.tsx` uses `?.` on values that cannot be
  missing; `HealthPresentation` is exported but unused; the clipboard stub in
  the settings tests is never removed.
- From 3B, tests: the "no second create" test relies on its text check; some
  Applications tests cover less than their names; live health and the immediate
  history reload on going online or offline are not asserted.
- From 3A: an error that arrives after its dialog was closed is no longer shown
  in a reopened dialog. Users page tests do not check the reload after a change,
  which field a server message sits under, the "Copied" reset, or the clipboard
  fallback.
- From 2B-3, comments: `AuthController` overstates that timing hides which
  usernames exist (it was not measured) and, like `MeResponse`, that "who am I"
  reads everything from the database (the username comes from the session).
  `StartStopFlow` says a success "is already audited"; the write is only
  attempted. Start, stop and alert messages now log under `StartStopFlow`.
- From 2B-3, tests: input order is not tested for editing; one test name claims
  trimming it does not test; some failure paths of start and stop are only
  partly checked.
- From 2B-2, comments: in `UserUpdateService` (the class comment covers only
  updates; "every check" leaves out two made earlier; old wording about
  `canManageRow`, "active user" and blank email), `HealthConfigRules` (one check
  returns nothing), `HealthController` (history and uptime wording) and
  `UptimeRange` (daylight saving).
- From 2B-2, tests: the uptime test can fail if run across midnight UTC and does
  not check hourly bars or future bars; the test named "never the settings" does
  not try to change them.

## How to continue, and how to add features

The cleanup (stages 1 to 3) is finished, and every batch was reviewed. The project is
not finished: more features will be added. The same method works for them:

1. Read the [README](../README.md), the [architecture note](ARCHITECTURE.md) and the
   [learning guide](LEARNING-GUIDE.md), then the code of the area.
2. Write a test first that shows the new behaviour (or, for a change, the current one),
   and see it fail for the right reason. Backend: `cd backend && ./gradlew spotlessApply
   test` with `SSH_CIPHER_KEY` set. Frontend: `npm run format:check`, `lint`,
   `typecheck`, `test`, `build`.
3. Make the change in small steps. Keep one class or file to one job, and say the
   non-obvious reason in a short comment.
4. Have the change reviewed by someone who did not write it, and fix what is found.
5. Update the documents that the change touches: the architecture note and learning
   guide (names and flows), [DECISIONS.md](DECISIONS.md) for a real decision, and this
   file.
6. Push the branch. Ask the owner before deploying, merging, rewriting history or
   replacing the TLS key. See "Open security item" above.

Found problems go in [refactor/FOUND-BUGS.md](refactor/FOUND-BUGS.md) first, and are
fixed separately, with the owner's agreement, because a fix changes behaviour. Fixed so
far: #8, #21, #22 and #23. The others are still recorded and not fixed. Note for the
Applications form: its late answers (Edit, connection test, save) are guarded by counters
in `useApplicationForm.ts`; a new request that answers into a form must do the same.
