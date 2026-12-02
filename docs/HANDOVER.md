# Handover

What a new developer needs to know to take over the project.

New here? Read the [README](../README.md), then the [learning guide](LEARNING-GUIDE.md).

## State of the project

- The code has been cleaned in stages without changing behaviour: first the safety net and the
  handover documents, then the backend one package at a time, then the frontend one page at a time.
  Every batch was reviewed by someone other than its author.
- All problems found during the cleanup are fixed or decided; the decisions are in
  [DECISIONS.md](DECISIONS.md).
- The project is not finished. More features will be added, using the method below.

## Known gaps

- **TLS key:** `caddy_certs/server.key` is tracked in Git, although the folder is in `.gitignore`.
  Whether the key is still in use is not recorded here. If it is, replace it. Deleting the file does
  not remove it from earlier commits, and changing history needs the team's decision.
- **Checks:** `.gitlab-ci.yml` runs the tests and checks, but the repository on GitHub has no
  workflow, so a push there runs nothing. Run the checks yourself (see below).
- **Coverage:** still low in the `application` and `health` packages and in much of the frontend.
  Add tests before changing them.
- **Not tested against real systems:** start, stop and logs on a target server, email and SMS
  delivery, restoring a backup, and rolling back a deployment.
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
   - Frontend: `npm run format:check`, `lint`, `typecheck`, `test`, `build`.
3. Make the change in small steps. Keep one class or file to one job, and say the non-obvious
   reason in a short comment.
4. Have the change reviewed by someone who did not write it, and fix what is found.
5. Update the documents that the change touches: the architecture note and learning guide (names
   and flows), [DECISIONS.md](DECISIONS.md) for a real decision, and this file.
6. Ask before deploying, merging, rewriting history or replacing the TLS key.

A problem you find along the way is recorded and fixed separately, because a fix changes behaviour;
the decision goes in [DECISIONS.md](DECISIONS.md). The Applications form guards its late answers
(Edit, connection test, save) with counters in `useApplicationForm.ts`; a new request that answers
into a form must do the same.

## Deploying

The steps, the data volumes, backups and rollback are in the [README](../README.md#deploy) and in
[DB-OPERATIONS.md](DB-OPERATIONS.md). Before a deployment, back up the database and keep the
running images under a rollback tag. A change without a schema change is rolled back by switching
the images, not by restoring the database.
