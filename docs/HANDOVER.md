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
| 2. Backend, one package at a time | Batch 2A done and independently reviewed ([plan](superpowers/plans/2026-12-01-clean-code-stage-2a.md)). Batch 2B next |
| 3. Frontend, one page at a time | Not started |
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

- **#7:** a fresh clone does not start until `backend/data` is created.
- **#3:** the health check reports `DOWN` when mail is not configured (seen with
  the local dev profile; production not tried).

## Open security item

`caddy_certs/server.key` is **tracked in Git**, although the folder is in
`.gitignore`. `.gitlab-ci.yml` has a note to rotate the key and deal with it in
history, and lets the secret scan fail until then. Whether the key is real,
still in use or already replaced is **not known**. If it is real and in use,
replace it first. Deleting the file does not remove it from past commits.
Changing Git history needs the owner's decision.

## Not verified

- Anything that needs a target server: connection test, start, stop, logs,
  health panels, maintenance, groups, assignments, live status.
- Email and SMS delivery.
- Running the containers together, and the deploy, backup and restore steps.
- The GitLab pipeline with these changes. `origin` is on GitHub and has no
  workflow there, so pushes to GitHub run no checks.
- Coverage is still low in `ssh`, `status`, `application` and most of the
  frontend. Add tests before changing them.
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

1. Write the plan for batch 2B: `ssh`, `status`, `websocket`, `security`, `user`,
   `health`, `application`, `auth`.

## How to continue

Order: batch 2B-1 (`ssh`, `status`, `websocket`, `security`), 2B-2 (`user`,
`health`), 2B-3 (`application`, `auth`), the frontend, then the final check.
Each batch: tests of current behaviour first, refactor, all checks, one
independent review, documents, push. Ask the owner before fixing a found bug,
deploying again, merging, rewriting history or replacing the TLS key. See "Open
security item" above.
