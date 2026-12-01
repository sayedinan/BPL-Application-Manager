# Baseline before the refactor

Measured 2026-12-01 on commit `dba75ab` plus the coverage tooling in the commit
that adds this file. Windows 11, Node 24.19.0, Docker 29.7.2, Gradle's Java 25
toolchain.

## Checks

| Check | Command | Result |
|---|---|---|
| Backend tests | `cd backend && SSH_CIPHER_KEY=<test key> ./gradlew test jacocoTestReport --rerun-tasks` | 278 passed, 0 failed, 0 skipped |
| Frontend tests | `cd frontend && npm test` | 102 passed |
| Frontend coverage | `cd frontend && npm run test:coverage` | 102 passed, report produced |
| Lint | `npm run lint` | 0 errors, 8 warnings (`react-refresh/only-export-components`) |
| Type check | `npm run typecheck` | passed |
| Production build | `npm run build` | passed |
| Docker images | `docker build ./backend`, `./frontend`, `./caddy` | all three built; backend 481 MB, frontend 76.7 MB, caddy 91.7 MB |

`docker compose up` was not run, so the containers have not been started together.

On Windows PowerShell, set the key with `$env:SSH_CIPHER_KEY = '<test key>'`
and run `.\gradlew.bat`.

## Coverage

Coverage shows which code ran during tests, not whether it was checked well.
There is no target. It shows where to add tests before changing code.

Backend total: **56.8% of lines, 47.0% of branches.**

| Backend package | Lines | Branches |
|---|---|---|
| `notification` | 0.8% | 0.0% |
| `maintenance` | 16.2% | 2.4% |
| `ssh` | 29.0% | 15.2% |
| `status` | 32.7% | 8.5% |
| `(root)` | 33.3% | n/a |
| `application` | 45.2% | 33.3% |
| `health` | 53.1% | 47.4% |
| `audit` | 54.0% | 32.1% |
| `log` | 68.7% | 45.7% |
| `config` | 71.2% | 54.5% |
| `common` | 73.8% | 61.8% |
| `user/dto` | 80.0% | 75.0% |
| `websocket` | 82.4% | 60.4% |
| `user` | 83.3% | 66.5% |
| `auth` | 91.2% | 81.2% |
| `security` | 98.6% | 87.5% |
| `ratelimit` | 100.0% | 80.0% |
| `auth/dto` | 100.0% | n/a |
| `accountDeletion` | 100.0% | 100.0% |

Frontend total: **23.87% of lines (392/1642), 18.29% of branches (306/1673).**

Files at or near 0%, largest areas first: `app/UsersPage.tsx`,
`health/HealthPanel.tsx`, `app/Dashboard.tsx`, `health/HealthSettingsModal.tsx`,
`app/ApplicationDetailsPage.tsx`, `app/ApplicationRow.tsx`,
`health/MaintenanceModal.tsx`, `auth/ChangePasswordPage.tsx`, most other files in
`health/`, and `lib/liveStream.ts`.

## After stage 2A (2026-12-01)

338 backend tests passed (278 at the baseline). Total: 68.6% of lines and 56.8%
of branches (before: 56.8% and 47.0%).

| Package | Lines before | Lines after | Branches before | Branches after |
|---|---|---|---|---|
| `accountDeletion` | 100.0% | 100.0% | 100.0% | 100.0% |
| `maintenance` | 16.2% | 96.8% | 2.4% | 97.5% |
| `audit` | 54.0% | 90.6% | 32.1% | 83.3% |
| `log` | 68.7% | 81.8% | 45.7% | 76.1% |
| `notification` | 0.8% | 89.0% | 0.0% | 85.7% |
| `ratelimit` | 100.0% | 100.0% | 80.0% | 80.0% |
| `config` | 71.2% | 70.7% | 54.5% | 54.5% |
| `common` | 73.8% | 93.0% | 61.8% | 78.9% |

## After stage 2B-1 (2026-12-01)

395 backend tests passed. Total: 74.9% of lines and 65.7% of branches.

| Package | Lines before | Lines after | Branches before | Branches after |
|---|---|---|---|---|
| `status` | 32.7% | 93.8% | 8.5% | 90.5% |
| `ssh` | 29.0% | 91.1% | 15.2% | 82.6% |
| `websocket` | 82.4% | 90.7% | 60.4% | 85.4% |
| `security` | 98.6% | 98.7% | 87.5% | 87.5% |

"Before" is the first baseline. The `websocket` package also gained a class from
`log`.

## After stage 2B-2 (2026-12-01)

429 backend tests passed. Total: 82.9% of lines and 76.0% of branches.

| Package | Lines before | Lines after | Branches before | Branches after |
|---|---|---|---|---|
| `user` | 83.3% | 94.3% | 66.5% | 91.3% |
| `user/dto` | 80.0% | 100.0% | 75.0% | 91.7% |
| `health` | 53.1% | 86.5% | 47.4% | 77.4% |

## After stage 2B-3 (2026-12-02), end of the backend

All backend tests passed. Total: 90.1% of lines and 81.7% of branches (first
baseline: 56.8% and 47.0%).

| Package | Lines before | Lines after | Branches before | Branches after |
|---|---|---|---|---|
| `application` | 45.2% | 84.0% | 33.3% | 71.4% |
| `auth` | 91.2% | 96.6% | 81.2% | 85.0% |

## After stage 3, the frontend (2026-12-02)

401 frontend tests passed (102 at the baseline). Total: 95.8% of lines (first
baseline: 23.9%). Lint: 0 warnings (first baseline: 8).

| Area | What was added |
|---|---|
| `app/` | Users, Applications, application page, Dashboard, log viewer, group dialog and routes |
| `health/` | health panel, settings and maintenance dialogs, badge rules, live health hook, uptime bars |
| `auth/`, `components/ui/`, `lib/` | sign-in, password change, user menu, toasts, live connection |

## What this means for stages 2 and 3

`notification`, `maintenance`, `ssh`, `status`, `application` and most of the
frontend need tests that pin current behaviour **before** they are refactored.
