# Decisions

Why things are the way they are. Only reasons that are written somewhere in the
repository are listed; the source is named. Add new entries at the end. Do not
rewrite an old entry: add one that replaces it.

Dates are when the source recorded the decision, where known.

| # | Date | Decision | Reason | Rejected | Source |
|---|---|---|---|---|---|
| 1 | 2026-11-23 | SQLite replaces PostgreSQL | One file and simple operations | Supporting both, which doubles every migration | The migration plan. The last PostgreSQL state is the Git tag `pre-sqlite` |
| 2 | 2026-11-23 | Run one backend instance | SQLite allows one writer; matches the deployment | Running several instances | Same |
| 3 | 2026-11-23 | Store times as epoch milliseconds in UTC | Cheap range and grouping queries. Cost: hard to read by hand | Text timestamps | Same |
| 4 | 2026-11-23 | Keep calling `AuditWriter` explicitly, in its own transaction, never inside a write transaction | An automatic aspect would recreate a lock deadlock | An annotation or aspect | Same, and the comment in `AuditWriter.java` |
| 5 | 2026-11-23 | Force Linux line endings for `gradlew` and shell scripts | Windows line endings broke the Docker build | Turning off `autocrlf` on each computer | Same, and `.gitattributes` |
| 6 | not dated | Online/offline is measured, not remembered from the last Start or Stop | A crash or an outside action left the stored status wrong | A stored RUNNING/STOPPED status | `STATUS-REDESIGN.md` section 1 |
| 7 | not dated | The measurement comes from each application's health endpoint | The reason for dropping the earlier SSH `status_script` design is **not fully recorded**. `STATUS-REDESIGN.md` first chose a script because not every application is a web server; `HEALTH-MONITORING.md` D3 kept it only as a fallback, which the code no longer has | SSH `status_script` | Those two documents and `StatusPollingOrchestrator.java` |
| 8 | not dated | One live status topic per application | A single global topic let every signed-in user read all status changes | A global topic | Comment in `WebSocketBroadcast.java` |
| 9 | not dated | Close live sockets when access ends | Access is checked only at subscribe time | Relying on the subscribe check | Comment in `LiveSocketRegistry.java` |
| 10 | 2026-11-30 | Data volumes are external and keep their old names | A renamed Compose project would otherwise create empty volumes and start with a blank database | Letting Compose create volumes | Comment in `docker-compose.yml` |
| 11 | not dated | Caddy compresses both API and static files | One place for compression | Compressing in two places | Comment in `Caddyfile` |
| 12 | 2026-12-01 | Clean the code in stages without intended behaviour changes | Each step can be checked and undone | A rewrite from scratch; cleaning only the worst files | Team decision, December 2026 |
| 13 | 2026-12-01 | Format with Prettier (120 characters) and Palantir Java Format | Smaller change than the other options; Palantir keeps four-space indentation | 100-character Prettier; Google Java Format; light cleanup only | Team decision, December 2026 |
| 14 | 2026-12-01 | Add Apache MINA SSHD as a test-only library | SSH sign-in and host key checking could not be tested without a server | Changing only comments in `ssh` | Project decision |
| 15 | 2026-12-02 | In the Applications form, an answer (to Edit, a connection test or a save) counts only for the form that is still open | A late answer could leave one application's data in the form that saves to another, verify an untested form, or close a newer one | Leaving it as it was | Tests in `ApplicationsPage.form.test.tsx` |
| 16 | 2026-12-02 | After a maintenance window, send the held-back offline alert once, and only if an outside change to offline was held back during it | Options: alert whenever offline (the old behaviour, which also alerted for an application stopped from the dashboard), never alert, or this. This keeps the real alert and survives a restart, because it reads the audit log | The other two options | Tests in `StatusReconcileTest` and `HeldBackAlertQueryTest` |
| 17 | 2026-12-02 | Editing an application keeps the stored SSH password and needs no new connection test while the address and username are unchanged and the password is empty | The server already keeps the stored password. A changed address or username would send it somewhere it was never tested, so those still need a test | Always retyping the password; skipping the test whenever the password is empty | Tests in `ApplicationsPage.form.test.tsx` |
| 18 | 2026-12-02 | Availability bars use true elapsed time: a day is 24 one-hour bars, and daylight saving is not followed | Simple and predictable. Asia/Dhaka has no daylight saving | Bars that follow local days of 23 or 25 hours, which changes the response shape | Project decision |
| 19 | 2026-12-02 | The Users page shows one temporary password at a time and has no reset screen yet | A planned feature may replace it | Adding a reset screen now | Project decision |
| 20 | 2026-12-02 | `/actuator/health` leaves out the mail check | Mail is optional, and a monitor that reports the whole app as down because of an optional feature gets ignored. Mail problems still show in the logs | Keeping mail in the answer | Test in `ActuatorHealthTest` |
