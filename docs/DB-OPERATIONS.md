# Database operations (SQLite)

The backend stores everything in one SQLite file. In Docker it lives on the named volume
`watchtowerData` as `/data/watchtower.db` (plus `watchtower.db-wal` and `watchtower.db-shm` while the app runs).
One backend instance only: SQLite allows a single writer process.

## First install

Compose does not create the volumes. On a new server, create them once before the first
`docker compose up`:

    docker volume create bpl-application-manager_watchtowerData
    docker volume create bpl-application-manager_watchtowerBackups
    docker volume create bpl-application-manager_caddy_data

Skip this on a server that already has them.

## Rules

- Keep `/data` on local disk or a Docker named volume. **Never on NFS/SMB**: SQLite file locking is
  unreliable there.
- Never copy `watchtower.db` while the app is running (a WAL database copied file-by-file can be corrupt).
  Use the nightly backup below.
- Never delete the volumes: they hold the database and the backups. `docker compose down -v` leaves
  external volumes alone, but `docker volume rm` does not.
- `audit_logs` is insert-only at the database level (triggers). A future purge must drop them in its
  migration.

## Backups

The app writes `watchtower-YYYYMMDD.db` into `/backups` (volume `watchtowerBackups`) every night at 03:15, using
`VACUUM INTO`, which makes a consistent copy while the app is running. Files older than 14 days
are deleted. A failed backup run keeps the older files.

**Backups on the same disk do not survive disk or host loss.** Copy them off the host regularly, for
example with a scheduled job on the host:

    docker compose cp backend:/backups/watchtower-$(date +%Y%m%d).db <off-host location>

(`docker compose cp` works on the distroless container; there is no shell or sqlite3 inside it.)

## Restore

1. `docker compose stop backend`
2. Put the chosen backup in place of the database. The container has no shell, so use a throwaway
   container on the same volumes:

       docker run --rm -v bpl-application-manager_watchtowerData:/data -v bpl-application-manager_watchtowerBackups:/backups alpine \
         sh -c "rm -f /data/watchtower.db-wal /data/watchtower.db-shm && cp /backups/watchtower-YYYYMMDD.db /data/watchtower.db && chown 65532:65532 /data/watchtower.db"

   The `-wal` and `-shm` files must be deleted, otherwise SQLite may replay a stale log over the restored file.
3. `docker compose start backend`
4. Everyone has to log in again only if the backup predates their session.

**These Docker steps have not been run yet** (no Docker daemon was available when they were written).
Test a restore at least once, on a scratch copy, before relying on the backups. The backup file
itself is verified by `SqliteBackupServiceTest` (`integrity_check` ok, data present).

## Changing text and lists without a redeploy

Two tables hold text that people can change. A change in `ui_override` shows after refreshing the page,
and one in `maintenance_note_option` the next time the maintenance dialog is opened. No restart is needed. **These changes are not checked against the key list or written to the audit log.**
Back up the database first (see Backups).

The backend container has no shell. Open the database from a temporary container on the same server,
**while the backend is running** (it worked on staging on 2026-12-27; the first run downloads
the `alpine` image and `sqlite`, so it needs internet access):

    docker run --rm -it -v bpl-application-manager_watchtowerData:/data alpine \
      sh -c "apk add -q sqlite && sqlite3 -cmd '.timeout 10000' /data/watchtower.db"

Type `.quit` to leave.

### Interface text and icons: `ui_override`

    -- See all texts
    SELECT key, value FROM ui_override;

    -- Add or change
    INSERT INTO ui_override (key, value) VALUES ('menu.auditLog', 'History')
    ON CONFLICT(key) DO UPDATE SET value = excluded.value;

    -- Delete: the default comes back
    DELETE FROM ui_override WHERE key = 'menu.auditLog';

Migration V9 adds every text and icon as a row, once, the first time the new backend starts. After that, edit the
rows here or in DBeaver or Beekeeper; a rebuild does not change them. If a default later changes in the code, the
row still wins. A deleted row does not come back, but the app then shows the default from the code.

In a text with an apostrophe, write it twice: `'Today''s work'`.

Menu, page titles, summary tiles and status names:

| Key | Default |
|---|---|
| `app.name` | Watchtower (beside the logo in the menu only) |
| `menu.section.monitor`, `menu.section.manage` | Monitor, Manage |
| `menu.dashboard`, `menu.auditLog`, `menu.applications`, `menu.users` | Dashboard, Audit log, Applications, Users (in the menu and as the page title) |
| `page.dashboard.description`, `page.auditLog.description`, `page.applications.description`, `page.users.description` | the line under each page title |
| `tile.all`, `tile.healthy`, `tile.attention`, `tile.maintenance` | Applications, Healthy, Need attention, Maintenance |
| `status.healthy`, `status.degraded`, `status.maintenance`, `status.offline`, `status.online` | Healthy, Degraded, Maintenance, Offline, Online (every status badge; users also show Online and Offline) |
| `status.checking`, `status.noRecentData`, `status.unreachable`, `status.down`, `status.unknown`, `status.badResponse` | Checking…, No recent data, Unreachable, Down, Unknown, Bad response (the health labels on the dashboard and on the application page) |

Dashboard page:

| Key | Default |
|---|---|
| `dashboard.loading` | Loading applications… |
| `dashboard.none.title` | No applications yet |
| `dashboard.none.title.user` | No applications assigned |
| `dashboard.none.description.sysAdmin` | Add the first application to start, stop and monitor it from here. |
| `dashboard.none.description.admin` | Ask a Sys.Admin to add one. |
| `dashboard.none.description.user` | Ask an admin to assign you the applications you need. |
| `dashboard.none.button.add` | Add application |
| `dashboard.search.placeholder` | Search applications (the search box's placeholder and name) |
| `dashboard.help.title` | How to read the hourly bars |
| `dashboard.help.text` | One bar per hour since midnight. A tall red bar means health checks failed that hour, a short green bar means every check passed, and a thin gray line means no data yet. The percentage is the share of today's checks that passed. |
| `dashboard.noMatch.title` | No applications match |
| `dashboard.noMatch.description` | Try a different search, or clear the filter. |
| `dashboard.noMatch.button.clear` | Clear filters |
| `dashboard.group.none` | Ungrouped |
| `dashboard.filter.label` | Filter applications |
| `dashboard.attention.one` | 1 needs attention |
| `dashboard.attention.many` | {count} need attention |
| `dashboard.attention.more` | and {count} more |
| `dashboard.list.label` | Applications |
| `dashboard.group.healthy` | {healthy} of {total} healthy |
| `dashboard.group.maintenance` | {count} in maintenance |
| `dashboard.column.status` | Status |
| `dashboard.column.application` | Application |
| `dashboard.column.today` | Today, by hour |
| `dashboard.row.startedAt` | Started {time} |
| `dashboard.row.up` | Up {duration} |
| `dashboard.row.notRunning` | Not running |
| `dashboard.row.openDetails` | {name}: open details |
| `dashboard.health.notMonitored` | Health not monitored |
| `dashboard.health.maintenance` | Until {to} · alerts held back |
| `dashboard.health.checked` | checked {ago} |
| `dashboard.health.waiting` | waiting for the first check |
| `dashboard.button.starting` | Starting… |
| `dashboard.button.stopping` | Stopping… |
| `dashboard.button.stop` | Stop |
| `dashboard.button.start` | Start |
| `dashboard.strip.notMonitored` | Not monitored |
| `dashboard.toast.started` | Started {name}. |
| `dashboard.toast.stopped` | Stopped {name}. |
| `dashboard.strip.none` | Today: no checks recorded yet |
| `dashboard.strip.passed` | Today: {percent} available. No failed checks. |
| `dashboard.strip.failed` | Today: {percent} available. Checks failed in the hours starting {hours}. |
| `dashboard.strip.percent` | {percent} up |
| `dashboard.strip.percentHint` | Share of today's health checks that passed |

Application page:

| Key | Default |
|---|---|
| `application.notFound.title` | Application not found |
| `application.notFound.description` | It may have been deleted, or it isn't assigned to you. |
| `application.loading` | Loading application… |
| `application.runningFor` | Running for {duration} |
| `application.button.maintenance` | Maintenance |
| `application.button.maintenanceOn` | Maintenance on |
| `application.button.maintenanceScheduled` | Maintenance scheduled |
| `application.button.healthSettings` | Health settings |
| `application.logs.title` | Logs |
| `application.logs.link.audit` | View audit entries |
| `application.status.title` | Status |
| `application.status.state` | State |
| `application.status.started` | Started |
| `application.status.runningFor` | Running for |
| `application.status.added` | Added |
| `application.history.title` | Uptime history |
| `application.history.totalUptime` | Total uptime |
| `application.history.totalDowntime` | Total downtime |
| `application.history.lastRan` | Last ran |
| `application.history.never` | Never |
| `application.history.onlineSince` | Online since |
| `application.history.offlineSince` | Offline since |
| `application.history.lastOnline` | Last went online |
| `application.history.lastOffline` | Last went offline |
| `application.history.recentChanges` | Recent changes |
| `application.history.loading` | Loading history… |
| `application.maintenance.active` | In maintenance until {to}. Offline and online alerts are held back. |
| `application.maintenance.activeBy` | In maintenance until {to} (started by {name}). Offline and online alerts are held back. |
| `application.maintenance.note` | Note: {note} |
| `application.maintenance.scheduled` | Maintenance scheduled from {from} to {to}. Alerts are held back only during that time. |
| `application.logs.toast.copied.one` | Copied 1 log line. |
| `application.logs.toast.copied.many` | Copied {count} log lines. |
| `application.logs.button.copy` | Copy log |
| `application.logs.output.label` | Application log output |
| `application.logs.loading` | Loading log… |
| `application.logs.none` | No log lines yet. |

Health panel:

| Key | Default |
|---|---|
| `health.liveHint` | Readings arrive the moment each check finishes |
| `health.live` | LIVE |
| `health.polling` | Polling |
| `health.lastChecked` | Last checked {ago} |
| `health.checkEvery` | checks about every {interval} |
| `health.loading` | Loading health… |
| `health.title` | Health |
| `health.notSetUp` | Health monitoring is not set up for this application. A Sys.Admin can set it up from the Applications page. |
| `health.vital.title` | Vital signs |
| `health.vital.reachable` | Reachable |
| `health.vital.yes` | Yes |
| `health.vital.no` | No |
| `health.vital.runningFor` | Running for |
| `health.vital.availability` | Availability (1 day) |
| `health.vital.availabilityValue` | {percent} of checks passed ({failed} of {checks} failed) |
| `health.metric.response` | Response time |
| `health.metric.cpu` | CPU |
| `health.metric.memory` | Memory |
| `health.metric.disk` | Disk |
| `health.history.show` | Show {metric} history |
| `health.history.hide` | Hide {metric} history |
| `health.history.showHint` | Show history |
| `health.history.hideHint` | Hide history |
| `health.history.metric.response` | response time |
| `health.history.metric.cpu` | CPU |
| `health.history.metric.memory` | memory |
| `health.history.metric.disk` | disk |
| `health.resources.title` | Resources |
| `health.memory.detail` | {used} of {limit} |
| `health.disk.free` | {free} free |
| `health.disk.freeOn` | {free} free on {path} |
| `health.disk.minimum` | (minimum {min}) |
| `health.systems.title` | Connected systems |
| `health.traffic.title` | Traffic |
| `health.traffic.requests` | Requests |
| `health.traffic.requestsValue` | {count} in the last {window} |
| `health.traffic.errors` | Errors |
| `health.traffic.errorRate` | Error rate |
| `health.traffic.latency` | Average latency |
| `health.certificate.title` | Security certificate |
| `health.certificate.expires` | Expires |
| `health.certificate.timeLeft` | Time left |
| `health.certificate.expired` | Expired |
| `health.certificate.days.one` | {count} day (used only for exactly 1) |
| `health.certificate.days` | {count} days |
| `health.about.title` | About this application |
| `health.about.description` | Description |
| `health.about.environment` | Environment |
| `health.about.version` | Version |
| `health.about.deployed` | Last deployed |
| `health.about.owner` | Owner |
| `health.about.contact` | Contact |
| `health.about.link.app` | Application |
| `health.about.link.docs` | Documentation |
| `health.about.link.runbook` | Runbook |
| `health.about.link.open` | Open |
| `health.technical.title` | Technical details |
| `health.technical.httpStatus` | HTTP status |
| `health.technical.failedChecks` | Failed checks in a row |
| `health.technical.reportedAt` | Reported at |
| `health.technical.contractVersion` | Contract version |
| `health.technical.commit` | Commit |
| `health.technical.branch` | Branch |
| `health.range.live` | Live |
| `health.range.day` | 1 day |
| `health.range.week` | 7 days |
| `health.range.month` | 1 month |
| `health.range.label` | Time range |
| `health.history.lastChecks` | Last {count} checks, since you opened this page |
| `health.history.collecting` | Collecting readings… graph appears after two checks. |
| `health.history.period` | {from} to now · red marks show failed checks |
| `health.history.notEnough` | Not enough data yet. |
| `health.history.loading` | Loading history… |
| `health.chart.values` | latest {latest} · peak {peak} |
| `health.chart.label` | {metric} over the selected period |
| `health.chart.noReading` | no reading |
| `health.chart.liveLabel` | {metric} over the last {count} checks |

Uptime bars (the `uptime.bar.*` keys also show on the Dashboard strip):

| Key | Default |
|---|---|
| `uptime.range.day` | 1 day |
| `uptime.range.week` | 7 days |
| `uptime.range.month` | 30 days |
| `uptime.today` | Today |
| `uptime.availability` | Availability {percent} |
| `uptime.bars.label` | Availability, {range} |
| `uptime.none` | No checks recorded in this period yet. |
| `uptime.bar.future` | not yet |
| `uptime.bar.noData` | no data |
| `uptime.bar.available` | {percent} available |
| `uptime.bar.down` | down {times} |

Applications page:

| Key | Default |
|---|---|
| `applicationList.button.add` | Add Application |
| `applicationList.loading` | Loading… |
| `applicationList.none` | No applications yet. Add one above. |
| `applicationList.column.name` | Name |
| `applicationList.column.status` | Status |
| `applicationList.column.actions` | Actions |
| `applicationList.button.health` | Health |
| `applicationList.button.health.label` | Health settings for {name} |
| `applicationList.button.group` | Group |
| `applicationList.button.group.label` | Group for {name} |
| `applicationList.button.group.none` | No group |
| `applicationList.button.edit` | Edit |
| `applicationList.button.edit.label` | Edit {name} |
| `applicationList.button.delete` | Delete |
| `applicationList.button.deleting` | Deleting… |
| `applicationList.button.delete.label` | Delete {name} |

Application form:

| Key | Default |
|---|---|
| `applicationForm.os.title` | Add Application |
| `applicationForm.os.question` | Which kind of server does the application run on? |
| `applicationForm.os.linux` | Linux server |
| `applicationForm.os.windows` | Windows server |
| `applicationForm.button.cancel` | Cancel |
| `applicationForm.title.edit` | Edit Application |
| `applicationForm.title.new` | New Application |
| `applicationForm.link.guide` | Setup guide |
| `applicationForm.label.name` | Name |
| `applicationForm.label.serverIp` | Server IP |
| `applicationForm.label.sshPort` | SSH Port |
| `applicationForm.label.sshUsername` | SSH Username |
| `applicationForm.label.sshPassword` | SSH Password |
| `applicationForm.os.current` | Server: {os} |
| `applicationForm.button.changeOs` | Change |
| `applicationForm.label.scriptType` | Script type |
| `applicationForm.label.startScript` | Start Script |
| `applicationForm.label.stopScript` | Stop Script |
| `applicationForm.label.logScript` | Log Script |
| `applicationForm.button.saving` | Saving… |
| `applicationForm.button.creating` | Creating… |
| `applicationForm.button.save` | Save Changes |
| `applicationForm.button.create` | Create Application |
| `applicationForm.button.test` | Test Connection |
| `applicationForm.button.testing` | Testing… |
| `applicationForm.button.check` | Check scripts |
| `applicationForm.button.checking` | Checking… |
| `applicationForm.messages.title` | Custom notification messages |
| `applicationForm.messages.emailStart` | Email — Start message |
| `applicationForm.messages.emailStop` | Email — Stop message |
| `applicationForm.messages.emailOnline` | Email — External online (⚠️ alert) |
| `applicationForm.messages.emailOffline` | Email — External offline (⚠️ alert) |
| `applicationForm.messages.smsStart` | SMS — Start message |
| `applicationForm.messages.smsStop` | SMS — Stop message |
| `applicationForm.messages.smsOnline` | SMS — External online |
| `applicationForm.messages.smsOffline` | SMS — External offline |

Group dialog:

| Key | Default |
|---|---|
| `applicationGroup.title` | Group |
| `applicationGroup.intro` | Applications in the same group are shown together on the Dashboard, with a "healthy" count for the group. Applications without a group are listed under "Ungrouped". |
| `applicationGroup.label.name` | Group name |
| `applicationGroup.placeholder.name` | e.g. Onboarding |
| `applicationGroup.button.remove` | Remove from group |
| `applicationGroup.button.cancel` | Cancel |
| `applicationGroup.button.save` | Save |

Health settings dialog:

| Key | Default |
|---|---|
| `healthSettings.title` | Health monitoring |
| `healthSettings.loading` | Loading settings… |
| `healthSettings.label.enabled` | Monitor this application through its health endpoint |
| `healthSettings.label.url` | Health URL |
| `healthSettings.link.spec` | Endpoint spec |
| `healthSettings.link.pdf` | Download PDF |
| `healthSettings.label.interval` | Check interval (seconds) |
| `healthSettings.button.remove` | Remove monitoring |
| `healthSettings.button.test` | Test connection |
| `healthSettings.button.save` | Save |
| `healthSettings.label.apiKey` | API key |
| `healthSettings.button.generate` | Generate a random key |
| `healthSettings.placeholder.apiKey` | Optional |
| `healthSettings.label.removeKey` | Remove the saved key |
| `healthSettings.button.copied` | Copied |
| `healthSettings.button.copy` | Copy |

Users page:

| Key | Default |
|---|---|
| `userList.button.add` | Add User |
| `userList.loading` | Loading… |
| `userList.none` | No users yet. |
| `userList.column.username` | Username |
| `userList.column.applications` | Applications |
| `userList.column.role` | Role |
| `userList.column.status` | Status |
| `userList.column.actions` | Actions |
| `userList.you` | (you) |
| `userList.applications.all` | All applications |
| `userList.applications.none` | None assigned |
| `userList.button.view` | View details |
| `userList.button.edit` | Edit |
| `userList.button.edit.label` | Edit {name} |
| `userList.button.delete` | Delete |
| `userList.button.delete.label` | Delete {name} |

New user and Edit user dialogs:

| Key | Default |
|---|---|
| `userForm.title.new` | New User |
| `userForm.title.edit` | Edit "{name}" |
| `userForm.label.fullName` | Full name |
| `userForm.label.username` | Username |
| `userForm.label.email` | Email |
| `userForm.label.phone` | Phone number |
| `userForm.label.phoneOptional` | Phone number (optional — for SMS alerts) |
| `userForm.label.role` | Role |
| `userForm.button.creating` | Creating… |
| `userForm.button.create` | Create User |
| `userForm.button.saving` | Saving… |
| `userForm.button.save` | Save |
| `userForm.button.cancel` | Cancel |
| `userForm.applications.title` | Assigned Applications |
| `userForm.applications.none` | No applications available. |
| `userForm.applications.hint` | Click an application to assign it, click again to remove it. |

User details dialog:

| Key | Default |
|---|---|
| `userDetails.title` | User details |
| `userDetails.label.fullName` | Full name |
| `userDetails.notSet` | Not set |
| `userDetails.label.username` | Username |
| `userDetails.label.email` | Email |
| `userDetails.none` | none |
| `userDetails.label.phone` | Phone |
| `userDetails.label.role` | Role |
| `userDetails.label.status` | Status |
| `userDetails.label.created` | Created |
| `userDetails.label.applications` | Applications |
| `userDetails.button.close` | Close |

Temporary password card:

| Key | Default |
|---|---|
| `userCreated.title` | User "{name}" created. |
| `userCreated.button.copied` | Copied ✓ |
| `userCreated.button.copy` | Copy password |
| `userCreated.button.dismiss` | Dismiss |

Audit log page:

| Key | Default |
|---|---|
| `auditLog.list.label` | Audit log entries |
| `auditLog.loading` | Loading entries… |
| `auditLog.noMatch` | No entries match these filters. |
| `auditLog.none` | No audit entries yet. |
| `auditLog.filter.search.label` | Search audit log |
| `auditLog.filter.search.placeholder` | Search |
| `auditLog.filter.user.label` | Filter by user |
| `auditLog.filter.user.all` | All users |
| `auditLog.filter.action.label` | Filter by action |
| `auditLog.filter.action.all` | All actions |
| `auditLog.filter.application.label` | Filter by application |
| `auditLog.filter.application.all` | All applications |
| `auditLog.filter.from` | From |
| `auditLog.filter.to` | To |
| `auditLog.count.matching` | {shown} of {loaded} entries match |
| `auditLog.count.all` | {count} entries |
| `auditLog.button.clear` | Clear filters |
| `auditLog.day.today` | Today |
| `auditLog.day.yesterday` | Yesterday |
| `auditLog.column.time` | Time |
| `auditLog.column.who` | Who |
| `auditLog.column.what` | What happened |
| `auditLog.column.result` | Result |

Live log status, on the Audit log page and in an application's logs:

| Key | Default |
|---|---|
| `logFeed.disconnected` | Disconnected |
| `logFeed.reconnecting` | Reconnecting… |
| `logFeed.live` | Live |
| `logFeed.button.reconnect` | Reconnect now |
| `logFeed.button.latest` | Jump to latest |

User menu and shared controls:

| Key | Default |
|---|---|
| `userMenu.changePassword` | Change password |
| `userMenu.changePassword.description` | Update your account password |
| `userMenu.signOut` | Sign out |
| `theme.toLight` | Switch to light mode |
| `theme.toDark` | Switch to dark mode |
| `dialog.close` | Close |
| `passwordField.show` | Show password |
| `passwordField.hide` | Hide password |

**Anyone who can open the sign-in page can read the texts in the next five tables, and `theme.*` and `passwordField.*`, without an account. Write nothing private in them: no names, server addresses, phone numbers or passwords.**

Sign-in layout, beside the form on wide screens:

| Key | Default |
|---|---|
| `authPage.headline.first` | Every application, |
| `authPage.headline.second` | one control room. |
| `authPage.tagline` | Start, stop and monitor your services from one place. |

Sign-in page:

| Key | Default |
|---|---|
| `signIn.title` | Sign in to Watchtower |
| `signIn.intro` | Use your account username and password. |
| `signIn.label.username` | Username |
| `signIn.label.password` | Password |
| `signIn.label.rememberMe` | Remember me |
| `signIn.button.signingIn` | Signing in… |
| `signIn.button.signIn` | Sign in |
| `signIn.link.forgotPassword` | Forgot password? |

Forgot password page:

| Key | Default |
|---|---|
| `forgotPassword.title` | Forgot password |
| `forgotPassword.intro` | Enter your username or email and we will send a reset link. |
| `forgotPassword.label.usernameOrEmail` | Username or email |
| `forgotPassword.button.sending` | Sending… |
| `forgotPassword.button.send` | Send reset link |
| `forgotPassword.link.back` | Back to sign in |

Reset password page:

| Key | Default |
|---|---|
| `resetPassword.title` | Reset password |
| `resetPassword.intro` | Choose a new password for your account. |
| `resetPassword.label.newPassword` | New password |
| `resetPassword.label.confirmPassword` | Confirm new password |
| `resetPassword.button.saving` | Saving… |
| `resetPassword.button.save` | Set new password |
| `resetPassword.link.newLink` | Request a new link |

Change password page:

| Key | Default |
|---|---|
| `changePassword.title` | Change Password |
| `changePassword.intro` | Enter your current password, then choose a new one. |
| `changePassword.label.currentPassword` | Current password |
| `changePassword.label.newPassword` | New password |
| `changePassword.label.confirmPassword` | Confirm new password |
| `changePassword.button.saving` | Saving… |
| `changePassword.button.save` | Save new password |

Icons:

| Key | Default |
|---|---|
| `icon.menu.dashboard`, `icon.menu.auditLog`, `icon.menu.applications`, `icon.menu.users` | `dashboard`, `list`, `server`, `users` |
| `icon.tile.all`, `icon.tile.healthy`, `icon.tile.attention`, `icon.tile.maintenance` | `server`, `check`, `alert`, `tool` |
| `maintenance.icon` | no icon |

An icon is one of: `alert`, `bell`, `calendar`, `chart`, `check`, `clock`, `dashboard`, `folder`, `globe`,
`home`, `info`, `list`, `lock`, `server`, `shield`, `star`, `tool`, `users`, `warning`, `wrench`.
Any other name shows the default.

Maintenance dialog:

| Key | Default |
|---|---|
| `maintenance.title` | Maintenance |
| `maintenance.intro` | the explanation at the top |
| `maintenance.status.active` | Maintenance is on until {to}. |
| `maintenance.status.scheduled` | Maintenance is scheduled from {from} to {to}. |
| `maintenance.label.from` | From |
| `maintenance.label.to` | To |
| `maintenance.label.note` | Note (optional) |
| `maintenance.placeholder.note` | Choose or type a note |
| `maintenance.button.end` | End maintenance now |
| `maintenance.button.cancelScheduled` | Cancel scheduled maintenance |
| `maintenance.button.cancel` | Cancel |
| `maintenance.button.update` | Update |
| `maintenance.button.save` | Save maintenance |

A value is plain text of at most 500 characters. Keep every `{…}` placeholder that the default has (for example `{to}` or `{count}`). If one is missing, or the key is misspelled, the default shows instead. Changing a name or a button's text does not change what it does or who can see it, so keep the meaning. Keep menu, tile and status names short: long ones wrap over several lines. Keep button, column and `dashboard.strip.percent` texts short too, because those columns are narrow. Each sentence has its own key, so renaming a status does not change sentences that mention it, such as "1 needs attention". The start and stop key also sets the spoken name of the button, so keep it describing the same action. The stop dialog, the delete and remove confirmations, the error messages, the fingerprint texts, the test and check results, the hints that state a rule, the role names, `Must change password`, the temporary-password note, the action names and results of audit entries, the sign-in, reset and password-change messages, the password rules, the answer to a reset request, the invalid-link message, and the forced-change sentence cannot be changed here. The defaults are in `frontend/src/lib/uiText.ts`.

Notes for the keys on the application page, in the health panel, on the Applications page and in its dialogs, on the Users page, on the Audit log page, in the shared controls, and on the sign-in and password pages:

- Values already include the sign or unit, so write `{percent}`, not `{percent}%`. Counts are plain numbers, and so is
  `{used}` in `health.memory.detail`: only its `{limit}` has the unit.
- `health.metric.*` names the row and graph. `health.history.metric.*` is the same name inside "Show … history".
- The maintenance button, the dialog title and the status have separate keys.
- Range button and row label texts must be short.
- Failure messages and text sent by the monitored application cannot be changed.
- `applicationList.button.*.label` is the button's spoken name; change it together with the visible name.
- `applicationForm.messages.*` are field labels, not the text of the emails and SMS.
- Keep `(seconds)` in `healthSettings.label.interval`, because the number is saved as seconds.
- The setup guides and some server errors still say "Test Connection", so check them before changing `applicationForm.button.test`.
- Keep table button texts and `applicationForm.label.sshPort` short, because the columns are narrow.
- `userList.button.*.label` is the button's spoken name; change it together with the visible name.
- `userList.applications.*` also shows in the details dialog.
- Messages such as "Full name is required." do not follow `userForm.label.*`.
- `auditLog.filter.*.label` is the spoken name of a filter or the search box.
- `auditLog.filter.from` and `auditLog.filter.to` also appear in "The From date is after the To date", so use a word that fits before "date".
- The time zone is added after `auditLog.column.time`.
- `dialog.close` is the X on every dialog, including the confirmations, so keep the meaning "close without doing anything".
- `theme.*` and `passwordField.*` are also used on the sign-in pages, so they are public too.
- These pages show the default text for a moment, until the overrides have loaded.
- The headline always has two lines, and neither can be empty, so split the sentence over `authPage.headline.first` and `authPage.headline.second`.
- `signIn.title` contains the product name and does not follow `app.name`.
- Messages such as "Username and password are required." do not follow the label keys.
- Keep the meaning of `signIn.label.rememberMe`: it keeps the user signed in for 30 days.
- `changePassword.intro` shows only when the user chose to change the password. `userMenu.changePassword` is the menu entry; `changePassword.title` is the page title.
- For developers: a new text on these pages must also be added to `PUBLIC_KEYS` in `UiOverrideController`. A backend test fails otherwise; after a frontend-only change, run it with `--rerun`.

### Suggested maintenance notes: `maintenance_note_option`

    INSERT INTO maintenance_note_option (note) VALUES ('Server restart');
    UPDATE maintenance_note_option SET note = 'Monthly patching' WHERE note = 'Monthly update';
    DELETE FROM maintenance_note_option WHERE note = 'Security patch';

Notes are unique, 1 to 200 characters. Notes already saved on a maintenance window do not change.

## Monitoring

- Free disk space on the `watchtowerData` volume.
- The size of `watchtower.db-wal`. A very large WAL means a long-lived reader is holding back checkpoints;
  the app's transactions are short, so it should stay small.
- Log lines `SQLite backup written:` (nightly) and `SQLite backup failed` (alert on this).
- HTTP 503 with code `DATABASE_BUSY`: a request waited longer than `busy_timeout` (10 s) for the
  write lock. Rare occurrences are expected under load; frequent ones mean something holds a
  transaction open too long (see the rule in `AuditWriter`).

## Capacity

Log lines are capped at 500 per application and health history is pruned nightly (03:30), so the file
stays small. `audit_logs` is the only table that grows without bound.

## One-off: the move from PostgreSQL (done)

The staging data was copied once from PostgreSQL to SQLite with a script that is no longer kept in
the repository. The last PostgreSQL state is the Git tag `pre-sqlite`; to go back, stop the app,
`git checkout pre-sqlite` and `docker compose up -d`.

## First Sys.Admin password

On the first start with an empty database, the backend writes the `admin` password to a file. It is not logged. In production, copy it out of the container:

```
docker compose cp backend:/data/initial-admin-password.txt ./initial-admin-password.txt
```

(In development it is `backend/data/initial-admin-password.txt`.) Sign in, change the password, then delete your copy. The backend deletes its own file at the next start after the password has been changed; until then the file stays on the data volume.
