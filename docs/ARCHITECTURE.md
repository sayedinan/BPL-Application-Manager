# Architecture

Where things live and how the main flows work. Backend paths below are inside
`backend/src/main/java/com/watchtower/admin/`; frontend paths are inside
`frontend/src/`. To set up and run, see the [README](../README.md).

## The big picture

```
Browser (React)
   |  HTTPS: /api/*, /ws
Caddy  ------------> nginx (serves the built frontend)
   |  /api/*, /ws, /actuator/health
Spring Boot backend ----> SQLite file
   |  SSH: start, stop and log scripts  ----> target servers
   |  HTTP(S): health endpoint          ----> target applications
   |  SMTP and SMS gateway              ----> email and SMS alerts
```

In local development there is no Caddy or nginx: the Vite server serves the
frontend and forwards `/api` and `/ws` to the backend.

There is **one backend instance**. SQLite allows one writer, and some locks are
held only in the backend's memory.

## Backend folders

| Folder | Job |
|---|---|
| `application` | Applications: list, create, edit, delete, start, stop, statistics, connection test, groups, script checking (`ShellCheckValidator`). Each application has a script type (`BASH`, `POWERSHELL` or `CMD`, column `script_type`, default `BASH`); ShellCheck runs only for `BASH`. PowerShell is syntax-checked on the server (`PowerShellSyntaxCheck`, parse only, through the same stdin mechanism as running; a syntax error is refused with `POWERSHELL_SYNTAX_FAILED`, an unreachable server saves with a warning). cmd gets basic checks that only warn (`CmdScriptCheck`). Test Connection returns `serverOs` (`ServerOsProbe`). `ScriptCommand` builds how each type runs: Bash as before; PowerShell/cmd use the fixed command `powershell -NoProfile -NonInteractive -Command -`, with a one-line wrapper on stdin and the script as base64 inside it, so there is no script length limit (`-EncodedCommand` is not used: Defender flags it) |
| `status` | Decides whether each application is online (`StatusPollingOrchestrator`) and records changes. `DashboardActions` remembers who pressed Start or Stop; `FlapDetector` limits repeated alerts |
| `health` | Calls health endpoints, reads the answer, stores latest results and history, health settings API |
| `maintenance` | Maintenance windows, during which external alerts are held back. The limits on a window are in `MaintenanceWindowRules`. The suggested notes come from the `maintenance_note_option` table |
| `uioverride` | Read-only API for the `ui_override` table, which replaces default text and icons in the web app ([how to change them](DB-OPERATIONS.md#changing-text-and-lists-without-a-redeploy)). Signed-in users get every override (`GET /api/v1/ui-overrides`), except during a forced password change; `GET /api/v1/public/ui-overrides` gives the texts of the sign-in and password pages without a session |
| `log` | Reads application logs over SSH while someone is watching, and sends new lines to browsers |
| `ssh` | SSH connections and running scripts (`SshConnection`). Each application has its own SSH port (default 22, column `ssh_port`); the port is part of the session cache key (host, port, user, fingerprint, purpose). Scripts can be sent on stdin (4-argument `runScriptWithTimeout(session, command, stdin, timeoutMs)`); output is decoded once as UTF-8 |
| `notification` | Email and SMS messages; both implement `Notifier`. Email layout is `EmailHtmlTemplate`; per-application wording is read by `CustomMessageLookup` |
| `audit` | Writes, reads and broadcasts the audit log. `AuditEntryResponse` is the JSON of one entry |
| `auth` | Login, logout, current user, password change, password rules, first admin (`SysAdminSeeder`) |
| `user` | User accounts and which applications a user is assigned |
| `accountDeletion` | Rule that stops users deleting themselves |
| `security` | Spring Security setup, request filters, roles and permissions |
| `ratelimit` | Limits on login attempts and request rates |
| `websocket` | Live connections: who may subscribe to what (`TopicAccess`), limits, sending updates (`WebSocketBroadcast`), disconnecting, and logout after the browser closes (`BrowserClosedLogout`) |
| `common` | Shared errors and their HTTP responses (`GlobalExceptionHandler`), encryption of stored SSH passwords and health API keys (`SshCredentialCipher`), repeat-request protection |
| `config` | SQLite dialect, password encoder, nightly backup |

Database structure is in `backend/src/main/resources/db/migration/`. Flyway runs
these files at startup. **Never edit a migration that has already run**; add a
new one.

## Frontend folders

| Folder | Job |
|---|---|
| `app` | Page layout, routes (`App.tsx`) and most pages: Dashboard, application details, Applications, Users, Logs |
| `auth` | Login and change-password pages, and the signed-in user (`AuthContext`) |
| `api` | The only place that builds API requests (`client.ts`) and endpoint paths (`endpoints.ts`) |
| `health` | Health panels, charts, settings and maintenance dialogs |
| `lib` | Shared logic; `liveStream.ts` is the shared live connection; `uiText.ts` holds the default text that the database can override |
| `components/ui` | Reusable buttons, dialogs, form fields and similar |
| `styles` | Global styles |

`logs/AuditLogBox.tsx` and `applicationDetails/AppLogs.tsx` (through `app/logs/useLogFeed.ts`) also subscribe to the log and audit topics.

## Flow: sign-in and every later request

1. `POST /api/v1/auth/login` (`AuthController`). `LoginAttemptLimiter` limits
   attempts. For an unknown username the code still compares a dummy password
   hash. Success and failure are audited.
2. On success any old session is ended and a new one is created. The browser
   gets a `SESSION` cookie that page scripts cannot read (HttpOnly). Sessions are
   stored through Spring Session JDBC. "Remember me" keeps it for 30 days.
3. When the page loads, `AuthHydrator.tsx` calls `GET /api/v1/auth/me`.
4. Later requests pass these checks (`security/SecurityConfig`): an absolute
   session age limit of 90 days (`AbsoluteSessionLifetimeFilter`), rate limits
   (`RateLimitFilter`), a required `X-WATCHTOWER-CSRF` header on requests that change
   data (`CsrfHeaderFilter`), and a forced password change
   (`PasswordChangeRequiredFilter`). Spring's built-in CSRF protection is turned
   off; the header filter is the replacement.
5. In the browser, `api/client.ts` adds the header. On a `401` it reloads to
   `/login`, unless the call opts out (the login request does).

## Permissions

The **server decides**. The frontend only hides what a user cannot use.

- `security/Rbac` is the table of which role may do which `Action`.
- `security/AccessGuard` is how request handlers apply it. `require(action)`
  checks the role; `requireApplication(action, id)` also checks that a User is
  assigned to that application. Admins and Sys.Admins can reach all applications.
- A few rules are elsewhere: `SecurityConfig` limits `create-admin` to
  Sys.Admin, and `ApplicationController.list` reads the role itself to choose
  which applications to return. The user endpoints and the audit log use
  `@PreAuthorize`, and `websocket/TopicAccess` has its own checks for the live
  log and audit topics. Changing `Rbac` changes none of these.
- Frontend guards are in `app/App.tsx` (`SysAdminOnly`, `AdminPlus`),
  `app/RequireAuth.tsx` and `app/Shell.tsx`.

## Flow: list applications

1. `app/Dashboard.tsx` (through `app/dashboard/useApplicationList.ts`) calls `GET /api/v1/applications`.
2. `ApplicationController.list` asks `ApplicationRepository` for all
   applications (Admin, Sys.Admin) or only assigned ones (User), with status.
3. It returns id, name, group, `online` and, if online, `startedAt`. No SSH or
   health call happens: the status comes from the database.

## How online and offline are decided

There is no status column on an application. `StatusPollingOrchestrator`
schedules a check for **every** application every 3 seconds.
`HealthCheckService.check` calls the health endpoint only when that
application's own interval is due (a forced check skips the wait).

| Health answer | Result |
|---|---|
| `UP` or `DEGRADED` | online |
| `UNKNOWN` | keep the previous state |
| `DOWN`, an error, or no valid answer | offline only after 2 failures in a row |
| No enabled health settings | keep the previous state |

When the state changes, the current state (`ApplicationStatusStreak`) and the
history row (`ApplicationStatusTransition`) are saved in one transaction. Then
the change is sent to browsers, audited, and log polling is started or stopped.
The first reading of a new application is not audited as a change.

A per-application lock makes sure two checks cannot record the same change or
apply results out of order.

## Flow: start or stop an application

Start and stop share one flow. Code: `StartStopFlow.run`, called by
`ApplicationController` after steps 2 and 3 below; what differs between the two is
in `StartStopAction`. The browser side is `handleStartStop` in `app/dashboard/useStartStop.ts`.

1. The browser sends `POST /api/v1/applications/{id}/start` (or `stop`) with a
   new `Idempotency-Key`.
2. Check permission: `requireApplication(CONTROL_APPLICATION, id)`.
3. `exclusively(id, ...)`: if another start, stop, edit or delete of this
   application is running, reject the request as busy.
4. Require health monitoring. Without it the result could never be confirmed.
5. `IdempotencyService` rejects a repeated key. Keys last 24 hours. A request
   with no key gets no repeat protection.
6. Remember who asked (`expectAction`), so the status change can be attributed.
7. Pause scheduled status checks for this application (`pauseFor`).
8. Connect over SSH, checking the saved host key fingerprint, and run the script
   with a 120 second limit. Then always resume checks (`resumeFor`).
9. If the script fails (or SSH cannot connect, or its exit code is not 0): forget who
   asked (`clearExpectedAction`), audit the failure, and return `502` with
   `SSH_COMMAND_FAILED`. No notification is sent.
10. **A successful script is not enough.** Check health about every second until
    the expected state appears: up to 60 seconds for start, 15 for stop.
11. If not confirmed: audit `STATUS_CONFIRMATION_TIMEOUT` and return an error.
    The change may still arrive. For 5 minutes, a matching change is recorded as
    a delayed dashboard action, not as an outside event.
12. If confirmed: audit success, send notifications (a notification failure does
    not fail the request), and respond.

## Changes made outside the dashboard

A status change with no matching dashboard action (a crash, a reboot, someone
using a terminal) is audited as `APPLICATION_ONLINE` or `APPLICATION_OFFLINE`
with source `EXTERNAL`, and alerts are sent.

- **Maintenance window:** the change is audited but the alert is held. When the
  window closes, `MaintenanceService` asks for an alert if the application is
  still offline.
- **Flapping:** 3 or more changes within 2 minutes stop the alerts. They resume
  with a change at least 60 seconds after the previous one. The audit log still
  records every change. This memory is lost on restart.

## Application logs

`LogPollingOrchestrator` runs the log script every 5 seconds **only while** the
application is online **and** someone is subscribed to its log topic.
`LogLineStore` keeps the lines. `LogDedup`
picks out the new lines. At most 500 lines per application are kept. The same
failure is recorded once rather than on every poll.

## Live updates

One STOMP-over-WebSocket endpoint, `/ws`.

| Topic | Content |
|---|---|
| `/topic/application-status/{id}` | online or offline changed |
| `/topic/application-health/{id}` | new health reading |
| `/topic/application-logs/{id}` | new log line |
| `/topic/audit-log` | new audit entry, sent after it is saved; admins only |

`websocket/WebSocketAccessInterceptor` checks each subscription (with the rules
in `TopicAccess`) and limits connections. Because the check happens only at subscribe time,
`LiveSocketRegistry` closes sockets when access ends (for example logout or a
role change). In the browser, `lib/liveStream.ts` keeps one connection for
status and health and reconnects it.

## Notifications

`EmailNotificationService` exists only when `MAIL_USERNAME` is set. SMS needs
that **and** `SMS_USER_ID`, because both SMS beans are inside the mail-conditional
`NotificationConfig`. For an application, recipients are admins plus the users
assigned to it (`NotificationRecipientResolver`).

## Audit log

`AuditWriter` writes each row in its own transaction.

> **Rule:** never call `AuditWriter` while a write transaction is open. SQLite
> has one writer, so the audit insert waits for your own transaction and then
> fails. Finish the database work in a `@Transactional` service method, let it
> return, and then audit. Read the comment at the top of `AuditWriter`.

The database blocks changes to existing audit rows with triggers.

## Scheduled jobs

| When | Job | Code |
|---|---|---|
| every 3 s per application | status check | `StatusPollingOrchestrator` |
| every 5 s, only while watched and online | log script | `LogPollingOrchestrator` |
| every 30 s | close ended maintenance windows, refresh newly started ones | `MaintenanceService` |
| every 30 s by default | check live sockets against sessions | `LiveSocketRegistry` |
| 03:15 daily by default | database backup | `config/SqliteBackupService` |
| 03:30 daily | delete health history older than 30 days | `HealthCheckService` |

## Known weak spots

`ApplicationController`, `AuthController` and `HealthController` are large and do
more than handle requests. Cleaning them is part of the refactor. Problems found
so far were fixed.
