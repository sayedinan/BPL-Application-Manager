# Decisions

Why things are the way they are. Only reasons that are written somewhere in the
repository are listed; the source is named. Add new entries at the end. Do not
rewrite an old entry: add one that replaces it.

Dates are when the source recorded the decision, where known.

| # | Date | Decision | Reason | Rejected | Source |
|---|---|---|---|---|---|
| 1 | 2026-11-23 | SQLite replaces PostgreSQL | One file and simple operations | Supporting both, which doubles every migration | `SQLITE-MIGRATION-PLAN.md` section 9. The last PostgreSQL state is the Git tag `pre-sqlite` |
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
| 12 | 2026-12-01 | Clean the code in stages without intended behaviour changes | Each step can be checked and undone | A rewrite from scratch; cleaning only the worst files | `docs/superpowers/specs/2026-12-01-clean-code-refactor-design.md` |
| 13 | 2026-12-01 | Format with Prettier (120 characters) and Palantir Java Format | Smaller change than the other options; Palantir keeps four-space indentation | 100-character Prettier; Google Java Format; light cleanup only | `docs/refactor/formatting-proposal.md` |
| 14 | 2026-12-01 | Add Apache MINA SSHD as a test-only library (model: Claude Sonnet 5.5 proposed, owner approved) | SSH sign-in and host key checking could not be tested without a server | Changing only comments in `ssh` | Owner, in the working session |
| 15 | 2026-12-01 | Push only `refactor/clean-code`, after each reviewed batch | `db_change` and `master` change only when the owner merges | Merging after each batch; pushing at the end | Owner, same |
| 16 | 2026-12-01 | Deploy this branch to staging, replacing the running app, with a database backup and kept images for rollback | The owner wants it run there | Testing beside the running app; local testing only | Owner, same |
| 17 | 2026-12-01 | Remove the hook that blocked commands naming the staging server | The owner removed it to allow staging work | Keeping the block | Owner, same |
| 18 | 2026-12-01 | Run batch reviews on Claude Sonnet 5.5 (written by Claude Sonnet 5.5) | The review model used before now needs paid usage credits, and the owner asked for Sonnet | Turning on credits; reviewing on Opus | Owner, in the working session |
| 19 | 2026-12-02 | Deploy only the frontend container to staging (commit `d561803`), keeping `rollback-92b9cd7` for it (written by Claude Sonnet 5.5, under the owner's standing OK to pull, build and test on staging) | The backend's code had not changed since the last deploy (comments only), so restarting it would drop live connections for nothing | Deploying everything; waiting | Owner, who told Claude to decide and write down the options |
| 20 | 2026-12-02 | Claude may push `refactor/clean-code` after the attribution and remote checks (written by Claude Sonnet 5.5) | The owner changed the git guard and said pushing is allowed | Owner pushing by hand | Owner |
| 21 | 2026-12-02 | Fix found bug #21: only the answer to the newest Edit press may fill the Applications form (written by Claude Sonnet 5.5) | A late answer could leave one application's data in the form that saves to another | Leaving it recorded; also guarding the connection test and late saves (#22, #23, left for a later decision) | Owner, who said "yes fix" |
| 22 | 2026-12-02 | Fix found bugs #22 and #23: a connection-test answer and a save answer only count for the form that is still open (written by Claude Sonnet 5.5) | A late answer could verify an untested form, put the wrong server's key into it, or close and blame the form open by then | Leaving them recorded | Owner, who said "fix both" |
| 23 | 2026-12-02 | Fix found bugs #15, #16, #10, #14, #11, #12 (written by Claude Sonnet 5.5) | Owner: fix all recorded bugs one by one. Options for #10: alert whenever offline (old), never alert, or alert only if an outside offline change was held back in the window. Chose the last: it keeps the real alert and survives a restart, because it reads the audit log | Undo: revert the commit; no migration or data change |
