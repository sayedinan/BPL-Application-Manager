# Windows Part 1: Script Type Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Each application records what kind of script it runs — Bash, PowerShell or cmd — and ShellCheck only checks Bash scripts.

**Architecture:** A `script_type` column (Flyway V4, default `BASH`) mapped to a Java enum `ScriptType`. The API takes an optional `scriptType` text field (on create, missing or blank means `BASH`; on update, missing or blank keeps the stored type). Saving runs ShellCheck for `BASH` only; for `POWERSHELL` and `CMD` the save succeeds with a warning that the scripts were not checked (real checks come in Part 3). The form gets a Script type dropdown. How scripts are **run** does not change in this part (Part 2).

**Release:** Part 1 is built and reviewed on its own but is **deployed together with Part 2**. On its own it would let a multi-line PowerShell script be saved (today ShellCheck refuses it) that still runs raw through cmd and fails at Start/Stop.

**Tech Stack:** Spring Boot 3 / Java 25, JPA on SQLite, Flyway; React + TypeScript + Vitest.

**Spec:** conversation decisions of 2026-12-03 — Windows plan Part 1: "Script type per application: Bash (default), PowerShell, cmd"; all three types; Bash stays unchanged. Later parts: Part 2 runs PowerShell/cmd correctly (wrapper, exit codes, UTF-8, CRLF; see Meaning of each type), Part 3 adds PowerShell/cmd checks and OS detection, Part 4 is the client setup guide.

## Meaning of each type

These are the meanings Part 2 implements; Part 1 only stores the choice.
- `BASH` — the script is sent as it is to the server's login shell (today's behaviour, unchanged).
- `POWERSHELL` — the script is PowerShell **code**. Part 2 wraps it (stop on first error, UTF-8 output, real exit code) and runs it with `powershell.exe`. Existing one-line scripts such as `powershell -NoProfile -Command "Start-Service X"` keep working (PowerShell can start PowerShell) but become unnecessary; `Start-Service X` alone is enough.
- `CMD` — the script is cmd code. Part 2 runs it explicitly with `cmd /c`, so it does not depend on the server's default SSH shell (Windows OpenSSH defaults to cmd, but an administrator can change it to PowerShell).

## Global Constraints

- Values, exactly: `BASH`, `POWERSHELL`, `CMD`. On **create**, missing, null or blank → `BASH`. On **update**, missing, null or blank → **keep the stored type** (an edit must never silently turn a PowerShell app into Bash). Matching is case-insensitive on input (`powershell` is accepted), using `toUpperCase(Locale.ROOT)` after trimming; stored and returned in upper case.
- Anything else: HTTP 400 with the text `Script type must be BASH, POWERSHELL or CMD`.
- Existing applications: after migration every row is `BASH`; nothing about them changes.
- Request body stays all-text (`ApplicationInput.requireTextFields`); `scriptType` is a string in requests and responses.
- Warning text for unchecked scripts, exactly: `PowerShell and cmd scripts are not checked yet: saved without checking.`
- The existing ShellCheck-unavailable warning (`Script validation unavailable: saved without checking.`) and its `SHELLCHECK_UNAVAILABLE` audit stay as they are for `BASH`.
- Migrations forward-only and additive; no CHECK constraint (validated in Java).
- Changing the script type does not require the SSH password again (it does not change where the password goes).

## Review Focus

1. **Existing app edited without sending `scriptType`** — the stored type is kept, not reset to `BASH`. (Task 2 test `updatingWithoutAScriptTypeKeepsIt`; Task 3 test `keeps the stored script type when editing` checks the form also sends it.)
2. **PowerShell script that ShellCheck would reject** (e.g. `$x = Get-Service; if ($x) { exit 1 }`) — must save with the not-checked warning, not a 400. (Task 2 test `powershellScriptsSkipShellCheck`.)
3. **Bash script with a ShellCheck error** — still refused exactly as before. (Task 2 test `bashScriptsAreStillChecked`.)
4. **Lower-case or padded input** (`" powershell "`) — accepted as `POWERSHELL`; `"pwsh"`, `"sh"`, `"BASH2"` → 400. (Task 2 test `scriptTypeIsValidated`.)
5. **ShellCheck missing from the container while saving a PowerShell app** — no ShellCheck call at all, so no `SHELLCHECK_UNAVAILABLE` audit row. (Task 2 test `powershellScriptsSkipShellCheck` asserts no such audit.)

---

### Task 1: Store the script type

**Files:**
- Create: `backend/src/main/resources/db/migration/V4__application_script_type.sql`
- Create: `backend/src/main/java/com/watchtower/admin/application/ScriptType.java`
- Modify: `backend/src/main/java/com/watchtower/admin/application/Application.java` (after `logScript`)
- Modify: migration-count assertions in `backend/src/test/java/com/watchtower/admin/db/FlywayFromScratchTest.java` and `backend/src/test/java/com/watchtower/admin/ApplicationBootTest.java` (3 → 4)
- Test: `backend/src/test/java/com/watchtower/admin/db/SqliteTypeRoundTripTest.java`

**Interfaces:**
- Produces: `enum ScriptType { BASH, POWERSHELL, CMD }` (package `application`); column `applications.script_type TEXT NOT NULL DEFAULT 'BASH'`; `Application#getScriptType(): ScriptType`, `setScriptType(ScriptType)`, field default `ScriptType.BASH`, mapped with `@Enumerated(EnumType.STRING)`.

- [ ] **Step 1: Write the failing tests** — `aNewApplicationIsBashAndKeepsAnotherScriptType` (save without setting → `BASH`; set `POWERSHELL`, reload → `POWERSHELL`) and `aRowWrittenWithoutTheScriptTypeIsBash` (raw JDBC insert without the column → `select script_type` = `"BASH"`), following the existing `aRowWrittenWithoutThePortGetsTheDatabaseDefault`.
- [ ] **Step 2: Run** `cd backend && ./gradlew test --tests '*SqliteTypeRoundTripTest*'` — expect FAIL (no `ScriptType`).
- [ ] **Step 3: Add** the migration (one `ALTER TABLE ... ADD COLUMN` line plus a short comment), the enum and the entity field.
- [ ] **Step 4: Run** the focused test → PASS; then `./gradlew test` once → all pass after the count bump.

### Task 2: API field, validation, and ShellCheck for Bash only

**Files:**
- Modify: `backend/src/main/java/com/watchtower/admin/application/ApplicationInput.java`
- Modify: `backend/src/main/java/com/watchtower/admin/application/ApplicationController.java` (`getApplication`, `createApplication`, `doUpdate`, `validateScripts`, `saved`)
- Test: `backend/src/test/java/com/watchtower/admin/application/ApplicationEndpointsTest.java` (field and validation) and `backend/src/test/java/com/watchtower/admin/application/ApplicationConflictAndWarningTest.java` (ShellCheck behaviour — it already mocks `ShellCheckValidator`; ShellCheck is not installed on dev machines)

**Interfaces:**
- Consumes: Task 1 `ScriptType` and accessors.
- Produces: `static ScriptType ApplicationInput.optionalScriptType(Map<String, Object> req, ScriptType whenMissing)` — returns `whenMissing` for missing/null/blank, otherwise the parsed type or the 400 from Global Constraints. Create passes `ScriptType.BASH`; update passes the stored `app.getScriptType()`. GET adds `"scriptType": "<NAME>"`. CREATE_APPLICATION audit detail adds `"scriptType"`.
- `validateScripts` takes the `ScriptType` first and returns the warning text to show, or `null` when the scripts were checked: `BASH` → today's behaviour (ShellCheck; unavailable → existing warning + audit); `POWERSHELL`/`CMD` → no ShellCheck call, returns the not-checked warning. `saved(String warning)` → 200 with `{"warning": ...}` when non-null, empty 200 otherwise.

- [ ] **Step 1: Write the failing tests:**
  - `creatingWithoutAScriptTypeStoresBash` — GET returns `"BASH"`.
  - `updatingWithoutAScriptTypeKeepsIt` — create with `"POWERSHELL"`, update without `scriptType` (and with `"  "`) → GET still `"POWERSHELL"`.
  - `scriptTypeIsValidated` — `" powershell "` → saved, GET `"POWERSHELL"`; `"cmd"` → `"CMD"`; each of `"pwsh"`, `"sh"`, `"BASH2"`, `"POWER SHELL"` → 400 with the exact text, on create and update.
  - In `ApplicationConflictAndWarningTest`: `powershellScriptsSkipShellCheck` — `scriptType: "POWERSHELL"` with start script `$x = Get-Service; if ($x) { exit 1 }` → 200 with the exact not-checked warning; the `ShellCheckValidator` mock is never called; no `SHELLCHECK_UNAVAILABLE` audit is written. Same for `"CMD"`.
  - In `ApplicationConflictAndWarningTest`: `bashScriptsAreStillChecked` — with the mock throwing `ShellCheckFailedException`, a `BASH` save is refused exactly as today; with it throwing `ShellCheckUnavailableException`, today's warning and audit are unchanged.
- [ ] **Step 2: Run** `./gradlew test --tests '*ApplicationEndpointsTest*' --tests '*ApplicationConflictAndWarningTest*'` — expect FAIL.
- [ ] **Step 3: Implement** the interfaces above.
- [ ] **Step 4: Run** focused tests, then `./gradlew test` once; run `./gradlew spotlessJavaCheck` and confirm no new files appear beyond the 11 that failed before this plan.

### Task 3: Script type dropdown in the form

**Files:**
- Modify: `frontend/src/app/applications/types.ts` (`FormState.scriptType: 'BASH' | 'POWERSHELL' | 'CMD'`, default `'BASH'`)
- Modify: `frontend/src/app/applications/useApplicationForm.ts` (send on create/update; load `detail.scriptType ?? 'BASH'` on edit)
- Modify: `frontend/src/app/applications/ApplicationForm.tsx` (a `<select>` labelled **Script type**, options shown as `Bash`, `PowerShell`, `cmd`, placed directly above the Start Script field, same label/input classes)
- Test: `frontend/src/app/ApplicationsPage.form.test.tsx`

**Interfaces:**
- Consumes: Task 2 API.
- Changing the script type does **not** clear the fingerprint or reset the connection test.
- When loading for edit, a `scriptType` that is not one of the three values falls back to `'BASH'` in the form, so the dropdown never shows an empty choice.

- [ ] **Step 1: Write the failing tests:**
  - `sends the chosen script type` — choose PowerShell → POST body has `scriptType: 'POWERSHELL'`.
  - `defaults to Bash` — new form shows Bash and sends `scriptType: 'BASH'`.
  - `keeps the stored script type when editing` — detail with `scriptType: 'CMD'` → select shows cmd; saving unchanged sends `'CMD'`.
  - `changing the script type keeps the connection test` — after a verified test, changing the type leaves Save enabled.
  - `an unknown stored script type shows Bash` — detail with `scriptType: 'ZSH'` → select shows Bash.
- [ ] **Step 2: Run** `cd frontend && npx vitest run src/app/ApplicationsPage.form.test.tsx` (from the `d:\` path in PowerShell — Git Bash's `D:` casing breaks vitest) — expect FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `npx vitest run` and `npx tsc --noEmit` → PASS.

### Task 4: Docs and full check

**Files:**
- Modify: `docs/ARCHITECTURE.md` (script type per application; ShellCheck only for Bash; running is unchanged until Part 2)
- Modify: `docs/HANDOVER.md` (Latest / Next lines: Part 2 is the Windows runner; **do not deploy Part 1 without Part 2**)

- [ ] **Step 1: Update both docs** in a few lines each, with no IP addresses or server names.
- [ ] **Step 2: Full check** — `cd backend && ./gradlew test`; `./gradlew spotlessJavaCheck` (only the 11 pre-existing files may fail); frontend `npx vitest run` and `npx tsc --noEmit` from the `d:\` path. Record outputs.
- [ ] **Step 3: Manual check** (by the user, local or staging; production waits for Part 2): edit the Windows test app, set Script type to PowerShell, save → the not-checked warning shows; edit again without touching the type → it is still PowerShell; Stop/Start still work with the existing one-line scripts (running is unchanged).

**Known gap (not in this plan):** `UPDATE_APPLICATION` audits no details, so a change of script type (like address and port) is not recorded. Pre-existing; a later change can add it.

**Undo:** unstage/restore the files. The V4 column can stay (older code ignores it); never edit V4 after it has run.
