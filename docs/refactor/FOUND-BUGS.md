# Found during the refactor, not fixed

Problems are recorded here and fixed separately, with the owner's agreement.

| # | Where | What | How it was seen |
|---|---|---|---|
| 1 | `frontend/Dockerfile` | Docker warns `NoEmptyContinuation` (line 56); a future Docker version may reject it | `docker build` output |
| 2 | `backend/Dockerfile` | The header comment targets an image under 150 MB; the built image is 481 MB | `docker images` after the baseline build |
| 3 | `/actuator/health` | Returns `DOWN` (HTTP 503) when mail settings are unset, although compose treats mail as optional. The Caddy route exists so a monitor can watch this endpoint | Local run, dev profile: 503, with repeated `Mail health check failed` and `AuthenticationFailedException` in the log. Production profile not run |
| 4 | **Comment corrected in batch 2B-3.** `SysAdminSeeder.java` | The class comment says the first password is printed to stdout; the code writes it to a file and never logs it | Reading the code; confirmed by the local run |
| 5 | **Comment corrected in batch 2B-3.** `SysAdminSeeder.java` | Comment text is mis-encoded (shows `Â§` and similar) | Text search |
| 6 | Dashboard, Admin role | With no applications, an Admin is told to "Ask an admin to assign you the applications", although Admins see all applications | Walkthrough, screenshot 11 |
| 7 | Backend, dev profile | On a fresh clone it does not start: the folder for `./data/bpl.db` is not created. `run.sh` and `run.bat` say the database file is created on first run and do not mention the folder. The README has a manual step as a workaround | Fresh clone, `gradlew bootRun`: `path to './data/bpl.db' ... does not exist` |
| 8 | **Fixed 2026-12-01 with the owner's agreement.** `.gitlab-ci.yml`, `test-backend` | The Java image has no `shellcheck`, so 3 tests of the script check (`ShellCheckValidatorTest`) are skipped and the job still passes | Ran the job's command in `eclipse-temurin:25-jdk`: 278 tests, 3 skipped, "shellcheck is not installed". After the fix, the two pipeline steps run in their images executed all 3 with none skipped. Not yet run on GitLab |
| 9 | Email and SMS times (`NotificationTimeFormatter`) | The month and AM/PM words follow the language of the server, because no language is set. A server set to another language would send them in that language | Code reading, and email tests failing when run with a Bangla language setting. The tests now set English; the app is unchanged |
| 10 | Maintenance window closing (`notifyIfStillOffline`) | The outside-the-dashboard offline alert is sent for any application that is offline, including one stopped from the dashboard or already offline before the window. It also counts toward flap detection | Review of batch 2B-1, code reading. Not reproduced |
| 11 | `FlapDetector` | One application's history is a plain `ArrayDeque` that the maintenance thread and a health-check thread could change at the same time. The code before the refactor did the same | Same |
| 12 | Live log topic (`WebSocketAccessInterceptor`) | `/007` is accepted as application 7 but counted under the text `007`, which avoids the one-per-connection check and the subscriber limit of application 7 | Same |
| 13 | Availability bars (`HealthStatistics`) | A day always gets 24 hourly bars. In a time zone with daylight saving, a 23-hour day ends in the next day and a 25-hour day loses its last hour. The code before the refactor did the same. Asia/Dhaka is not affected at present | Review of batch 2B-2, code reading. Not reproduced |
| 14 | Statistics, "last ran" (`AuditLogReader.lastStartedAt`) | A failed or unconfirmed start also counts, because the result of the audit entry is not checked | Review of batch 2B-3, code reading. Not reproduced |
| 15 | Sign-out and session age filter | The full session ID is written to the log at INFO level. A session ID works like a password while the session lives | Same |
| 16 | Password change | If ending the other sessions fails after the new password is saved, the request errors, no success is audited and other sessions may stay signed in. The code before the refactor did the same | Same |
| 17 | Users page | A create or save that finishes late closes whichever new-user or edit dialog is open by then, and what was typed there is lost | Review of batch 3A, code reading. Not reproduced |
| 18 | Users page | A reload of the list that succeeds clears any error, so "delete failed" disappears within 15 seconds | Same |
| 19 | Users page, "Copy password" | When the clipboard is blocked, the fallback does not check its result, so it can say "Copied" when nothing was copied | Same |
| 20 | Users page | There is room for one temporary password. Creating another account replaces one that was not dismissed, and no screen offers to reset a password, although the server can | Same |
| 21 | **Fixed 2026-12-02 with the owner's agreement** (only the answer to the newest Edit press counts; tests in `ApplicationsPage.form.test.tsx`). Applications page, Edit | **Can save one application's data onto another.** The list stays clickable while the details load. After Edit on A then quickly on B, a late answer for A fills the form that will save to B. A late answer can also fill a New form. Saving still needs a connection test, and the server refuses a name that another application has | Review of batch 3B, code reading. Not reproduced |
| 22 | Applications page, connection test | An answer that arrives after the address, username or password changed, or after the form was closed, is applied to the current form. It can allow saving details that were never tested | Same |
| 23 | Applications page, saving | A save that finishes late closes whichever form is open by then (like #17) | Same. Since the fix for #21 it also drops an Edit that was still loading, so the next Edit press has to be repeated |
| 24 | Application page | A late list answer can briefly show the previous application under the new address | Same |
| 25 | Applications page, editing | The password must be typed again to save any change, because saving needs a connection test, although the server would keep the stored one | Reading the code while testing |
| 26 | Health panel | The day figures ("Availability (1 day)") are loaded without a way to cancel. If the panel were reused for another application, a late answer could show the old application's figures | Review of batch 3C, code reading. Not reproduced |
| 27 | Health panel | The "Polling" tooltip always says "every 10 seconds", whatever interval is set | Same |
| 28 | Log viewer | The live connection starts at the same time as the stored history is loaded. When the history arrives it replaces everything, so a line or entry that arrived live a moment earlier is lost | Review of batch 3D, code reading. Not reproduced |
| 29 | Log viewer, "Reconnect now" | It only restarts the live connection and does not load the history again, so lines missed during the outage are not filled in | Same |
