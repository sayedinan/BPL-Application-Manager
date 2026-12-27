# Handover

What a new developer needs to know to take over the project.

New here? Read the [README](../README.md), then the [learning guide](LEARNING-GUIDE.md).

## State of the project

- The code has been cleaned in stages without changing behaviour: first the safety net and the
  handover documents, then the backend one package at a time, then the frontend one page at a time.
  Every batch was reviewed by someone other than its author.
- All problems found during the cleanup are fixed or decided.
- The project is not finished. More features will be added, using the method below.
- Latest: each application has its own SSH port (default 22). On update, a changed address or
  port asks for the SSH password again; in the form, a changed port needs a new Test Connection.
- Also: each application has a script type (Bash, PowerShell or cmd; default Bash). ShellCheck runs
  only for Bash. This is Part 1 of "Windows mode".
- Latest: Part 2 done, the Windows runner (`ScriptCommand`). PowerShell/cmd run through the fixed
  command `powershell -NoProfile -NonInteractive -Command -` with a one-line wrapper on stdin
  (script as base64 inside; no length limit). `-EncodedCommand` is ruled out (Defender flags it).
  **Parts 1 and 2 deploy together.**
- Latest: Part 3 done, script checks and OS detection. On save, PowerShell is parsed on the server (parse only, same stdin mechanism; a syntax error refuses the save, an unreachable server saves with a warning); cmd gets basic checks that only warn. Test Connection reports `serverOs`, and the form shows a note when the script type does not match. Editing a PowerShell application holds that application's lock while the server check runs, up to about 70 s. Changing the address, port or host-key fingerprint of an application requires the SSH password again, and a new address or port also needs a new host-key fingerprint (from Test Connection).
- 2026-12-09: Check scripts button (POST /api/v1/applications/check-scripts and /{id}/check-scripts; plan docs/superpowers/plans/2026-12-09-check-scripts-button.md).
- Latest: 2026-12-27, times read from the database could be mixed up between parallel requests (an application in maintenance shown as Healthy). Cause: Hibernate 6.6 shares one calendar for `Instant` and the SQLite driver changes it on every read. `preferred_instant_jdbc_type: TIMESTAMP` in `application.yml` avoids it; keep it until a Hibernate version without the shared calendar is used. Stored values have the same format.
- 2026-12-27, certificate, address check and three small page fixes. The certificate folder can be outside the repository (`CADDY_CERTS_DIR`), and Caddy no longer exempts `localhost` (checks on the server send the Host header; not deployed yet). The reset form works in development mode, a certificate shows "1 day", and `{constructor}` in an override shows as typed.
- 2026-12-27: the maintenance dialog's text, title icon and suggested notes, and the menu, page titles, summary tiles, status names and their icons, and the Dashboard page's text, the application page's text, the Applications page and its forms including health settings, and the hourly bar tooltips, can be changed in the database without a redeploy ([how](DB-OPERATIONS.md#changing-text-and-lists-without-a-redeploy); plan docs/superpowers/plans/2026-12-27-ui-override.md). Also done: the Audit log page with the shared log parts, the Users page and its forms, the shared dialog and password controls, and the sign-in, forgot-password, reset-password and change-password pages. Left: the toast close button, the 403 page, the spoken names in the page frame (skip link, menu button), the browser tab title, and an admin screen; only if needed.
- 2026-12-27: migration V9 adds every interface text and icon to `ui_override`, so they are edited in the table. A new text in `uiText.ts` also needs a row in a new migration.
- 2026-12-27: the backend uses Spring Boot 4.2 (was 3.5), with Jackson 3 (`tools.jackson`) and Hibernate 7.4. Not deployed yet. A new setting of our own (`@Value`) also needs an entry in `backend/src/main/resources/META-INF/additional-spring-configuration-metadata.json`, or VS Code reports it as unknown; run "Java: Rebuild Projects" afterwards.
- Next: manual checks on the Windows test server (see the Part 3 plan, Task 5), then the commit decision.

## Known gaps

- **TLS key:** the old key, `caddy_certs/server.key`, is in Git, so treat it as public.
  - `CADDY_CERTS_DIR` in `.env` now allows a certificate folder outside the repository (README,
    HTTPS certificate). Unset, `./caddy_certs` is still used.
  - The switch on the server is **not done yet**. When it is, record the date and the
    certificate's end date here.
  - Removing the key from Git history still needs the team's decision.
- **Checks:** `.gitlab-ci.yml` runs the tests and checks, but the repository on GitHub has no
  workflow, so a push there runs nothing. Run the checks yourself (see below).
- **Coverage:** still low in the `application` and `health` packages and in much of the frontend.
  Add tests before changing them.
- **Not tested against real systems:** email and SMS delivery, restoring a backup, and rolling
  back a deployment. Start, stop and logs were tried by hand once (2026-12-03) against a Windows
  test server over OpenSSH, with one-line `powershell -NoProfile -Command "..."` scripts, and
  worked without code changes. There are no automated tests against a real server.
- **PowerShell check unavailable:** when the server cannot run the PowerShell syntax check, the save succeeds with a warning but this is not audited (unlike `SHELLCHECK_UNAVAILABLE`). Adding it needs a new entry in `AuditWriter.ALLOWED_ACTIONS`.
- **Guides:** no newcomer has followed the learning guide from start to finish yet.

## Do not

- Run `docker compose up` or `down` on a computer with real data unless you mean to deploy, and
  never remove the data volumes.
- Edit a database migration that has run.
- Change the production `SSH_CIPHER_KEY`. Saved SSH passwords **and health API keys** depend on it;
  a wrong key can mark applications offline and send alerts ([README, Deploy](../README.md#deploy)).
- Call `AuditWriter` inside a write transaction.
- Add a real server, email address or phone number to a local or test setup.

## How to continue, and how to add features

1. Read the [README](../README.md), the [architecture note](ARCHITECTURE.md) and the
   [learning guide](LEARNING-GUIDE.md), then the code of the area.
2. Write a test first that shows the new behaviour (or, for a change, the current one), and see it
   fail for the right reason.
   - Backend: `cd backend && ./gradlew spotlessApply test`, with `SSH_CIPHER_KEY` set.
     On Windows, Spotless expects CRLF line endings, but `spotlessApply -PspotlessIdeHook=<file>` writes LF:
     convert the file afterwards (`sed -i 's/\r\?$/\r/' <file>`). `spotlessJavaCheck` lists only some failing
     files per run, so recheck until only the 11 known files (health, notification and some test
     classes) remain. Run vitest from the lower-case `d:\` path; `D:` from Git Bash loads it twice.
   - Frontend: `npm run format:check`, `lint`, `typecheck`, `test`, `build`.
3. Make the change in small steps. Keep one class or file to one job, and say the non-obvious
   reason in a short comment.
4. Have the change reviewed by someone who did not write it, and fix what is found.
5. Update the documents that the change touches: the architecture note and learning guide (names
   and flows), and this file.
6. Ask before deploying, merging, rewriting history or replacing the TLS key.

A problem you find along the way is recorded and fixed separately, because a fix changes behaviour;
say why in the commit message. The Applications form guards its late answers
(Edit, connection test, save) with counters in `useApplicationForm.ts`; a new request that answers
into a form must do the same.

## Deploying

The steps, the data volumes, backups and rollback are in the [README](../README.md#deploy) and in
[DB-OPERATIONS.md](DB-OPERATIONS.md). Before a deployment, back up the database and keep the
running images under a rollback tag. A change without a schema change is rolled back by switching
the images, not by restoring the database.
