# SSH Port Field Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Each application stores its own SSH port (default 22), and every SSH connection the app makes uses it.

**Architecture:** A new `ssh_port` column on `applications` (Flyway V3, default 22, so existing rows keep working). `SshConnection` stops holding one fixed port and takes the port on every call; the port joins the session cache key. The controller reads an optional `sshPort` text field (blank or missing means 22), and the form gets a Port input next to Server IP.

**Tech Stack:** Spring Boot 3 / Java 25, JPA on SQLite, Flyway, JSch (mwiede 2.28.8), Apache MINA SSHD in tests; React + TypeScript + Vitest frontend.

**Spec:** this conversation's decisions (2026-12-03): "SSH port field, default 22 if not written anything"; needed because servers behind NAT expose SSH on another port (the test case: outside port 10022 was RDP, so SSH needs its own port such as 10023).

## Global Constraints

- Default port is **22** when the field is missing, null or blank, in the API and in the database.
- Valid port: whole number **1–65535**, digits only (no sign, no spaces inside). Anything else: HTTP 400 with the text `SSH port must be a number from 1 to 65535`.
- The request body stays all-text: `sshPort` is sent as a string (`ApplicationInput.requireTextFields` rejects non-strings). The GET response returns `sshPort` as a number.
- Migrations are forward-only and additive (`db/migration/README.md`); no CHECK constraint, validation lives in Java.
- No behaviour change for existing applications: after migration every row has port 22.
- The host-key rule is unchanged: no password is sent before the fingerprint matches.

## Review Focus

1. **Port changed on edit, password left blank** — the stored password must not go to a different endpoint; expect the same 400 as a changed address. (Task 3 test `changingThePortNeedsThePasswordAgain`.)
2. **Same host and user, two ports** (two apps behind one NAT IP) — they must not share a cached SSH session. (Task 2 test `sessionsOnDifferentPortsAreNotShared`.)
3. **Port typed with spaces or as `022` / `+22` / `70000`** — trim surrounding spaces; `022` is 22; `+22`, `70000`, `abc`, `0` are 400. (Task 3 test `portIsValidated`.)
4. **Test Connection on a non-22 port** — the fingerprint step and the sign-in step must both use the typed port, or the fingerprint read comes from the wrong server. (Task 2 tests use a random-port server; Task 3 test `testConnectionUsesThePort`.)
5. **Editing an old application** — the form must show 22, and saving without touching it must keep 22. (Task 4 test `shows the stored port when editing`.)

---

### Task 1: Store the port

**Files:**
- Create: `backend/src/main/resources/db/migration/V3__application_ssh_port.sql`
- Modify: `backend/src/main/java/com/watchtower/admin/application/Application.java` (after `sshUsername`)
- Test: `backend/src/test/java/com/watchtower/admin/db/SqliteTypeRoundTripTest.java` (add one test)

**Interfaces:**
- Produces: column `applications.ssh_port INTEGER NOT NULL DEFAULT 22`; `Application#getSshPort(): int`, `Application#setSshPort(int)`; field initialised to `22` in Java so new entities default too.

- [ ] **Step 1: Write the failing test** `aNewApplicationHasPort22AndKeepsAnotherPort`: save an `Application` without setting the port, reload → `getSshPort() == 22`; set 10023, save, reload → `10023`.
- [ ] **Step 2: Run it** — `cd backend && ./gradlew test --tests '*SqliteTypeRoundTripTest*'` — expect FAIL (no `getSshPort`).
- [ ] **Step 3: Add the migration** — one line: `ALTER TABLE applications ADD COLUMN ssh_port INTEGER NOT NULL DEFAULT 22;` with a comment saying existing rows get 22 and the range is checked in Java.
- [ ] **Step 4: Add the entity field** — `@Column(name = "ssh_port", nullable = false) private int sshPort = 22;` plus getter/setter.
- [ ] **Step 5: Run the test** — expect PASS. Then `./gradlew test` — all existing tests pass (Flyway applies V3 on the test DB).
- [ ] **Step 6: Commit** — `feat: store an SSH port per application, default 22`

### Task 2: Connect on the stored port

**Files:**
- Modify: `backend/src/main/java/com/watchtower/admin/ssh/SshConnection.java`
- Modify callers: `application/StartStopFlow.java:139`, `log/LogPollingOrchestrator.java:141,146`, `application/ApplicationController.java:205,209,519-520` (controller callers get the port in Task 3; here pass `app.getSshPort()` where an `Application` is at hand, and `22` temporarily in `testConnection`)
- Test: `backend/src/test/java/com/watchtower/admin/ssh/SshConnectionTest.java`, `application/SshHostKeyRequiredTest.java`, `ssh/SshStderrTest.java` (update calls)

**Interfaces:**
- Consumes: `Application#getSshPort()` (Task 1).
- Produces (replacing the current overloads; port always follows host):
  - `Session connect(String host, int port, String user, String pass, String fingerprint)` — purpose `"default"`
  - `Session connect(String host, int port, String user, String pass, String fingerprint, String purpose)`
  - `Session openUncached(String host, int port, String user, String pass, String fingerprint)`
  - `String readHostKeyFingerprint(String host, int port, String user)`
  - `void invalidateCache(String host, int port, String user, String fingerprint, String purpose)`
  - `void closeConnection(String host, int port, String user, String fingerprint)` and the 5-arg `purpose` variant
  - Cache key: `host:port:user:fingerprint:purpose`.
  - Remove the `port` field, the `SSH_PORT` constant and the package-private `SshConnection(int port)` constructor; tests pass `server.getPort()` per call instead.

- [ ] **Step 1: Update `SshConnectionTest`** to the new signatures (`new SshConnection()`, `server.getPort()` in every call) and add `sessionsOnDifferentPortsAreNotShared`: start a second MINA server on another free port with the same password authenticator; connect to both with the same host/user (each with its own fingerprint) → two different `Session` objects, both connected; `closeConnection` on one leaves the other connected.
- [ ] **Step 2: Run** `./gradlew test --tests '*SshConnectionTest*'` — expect compile FAIL.
- [ ] **Step 3: Change `SshConnection`** to the signatures above; `jsch.getSession(user, host, port)` uses the argument.
- [ ] **Step 4: Update every caller** listed under Files, plus `SshHostKeyRequiredTest` (port 22) and `SshStderrTest`.
- [ ] **Step 5: Run** `./gradlew test` — all PASS.
- [ ] **Step 6: Commit** — `feat: connect over SSH on each application's own port`

### Task 3: Accept, validate and return the port in the API

**Files:**
- Modify: `backend/src/main/java/com/watchtower/admin/application/ApplicationInput.java`
- Modify: `backend/src/main/java/com/watchtower/admin/application/ApplicationController.java` (`getApplication`, `testConnection`, `auditConnectionTest`, `createApplication`, `doUpdate`, `closeSshSessions` and its delete caller near line 490)
- Test: `backend/src/test/java/com/watchtower/admin/application/ApplicationEndpointsTest.java`

**Interfaces:**
- Consumes: Task 1 entity accessors, Task 2 signatures.
- Produces: `static int ApplicationInput.optionalSshPort(Map<String, Object> req)` — missing/null/blank → 22; trimmed digits 1–65535 → value; else `invalid("SSH port must be a number from 1 to 65535")`. Accept at most 5 digits before parsing so huge strings cannot overflow.
- API: request field `sshPort` (string, optional) on create, update and test-connection; `GET /applications/{id}` adds `"sshPort": <int>`. Audit detail maps for `TEST_CONNECTION` and `CREATE_APPLICATION` add `"sshPort"`.
- Update rule: `newHost` becomes "address **or port** changed"; its error text becomes `The server address or port changed. Enter the SSH password again.`. Close the old sessions with the **old** port.

- [ ] **Step 1: Write the failing tests** in `ApplicationEndpointsTest`:
  - `creatingWithoutAPortStores22` — create without `sshPort` → GET returns `sshPort == 22`.
  - `creatingWithAPortStoresIt` — `"sshPort": "10023"` → GET returns `10023`.
  - `portIsValidated` — `" 10023 "` and `"022"` accepted (10023, 22); each of `"0"`, `"65536"`, `"70000"`, `"+22"`, `"-1"`, `"abc"`, `"1 2"`, `"999999999999"` → 400 with the exact text above.
  - `changingThePortNeedsThePasswordAgain` — update an app with a new port and blank password → 400 with the new text; same update with a password → saved, GET shows the new port.
  - `testConnectionUsesThePort` — point test-connection at the MINA test server's random port (reuse the setup pattern from `SshConnectionTest`, or the existing fake used here if one exists) with no fingerprint → `CONFIRM_HOST_KEY` and a fingerprint; with `sshPort` omitted against that server → 502 (nothing listens on 22).
- [ ] **Step 2: Run** `./gradlew test --tests '*ApplicationEndpointsTest*'` — expect FAIL.
- [ ] **Step 3: Implement `optionalSshPort`** and wire it into the controller methods listed above.
- [ ] **Step 4: Run** `./gradlew test` — all PASS.
- [ ] **Step 5: Commit** — `feat: accept and show an SSH port on applications`

### Task 4: Port field in the form

**Files:**
- Modify: `frontend/src/app/applications/types.ts` (`FormState.sshPort: string`, empty-form default `''`)
- Modify: `frontend/src/app/applications/useApplicationForm.ts` (send, load, reset-on-change, `stored`, `keepsStoredConnection`)
- Modify: `frontend/src/app/applications/ApplicationForm.tsx` (input next to Server IP)
- Test: `frontend/src/app/ApplicationsPage.form.test.tsx`

**Interfaces:**
- Consumes: API from Task 3.
- Behaviour:
  - Input labelled **SSH Port**, `inputMode="numeric"`, placeholder `22`, not required; laid out in a two-column grid with Server IP (IP wider, port narrow).
  - Create, update and test-connection send `sshPort: form.sshPort.trim() || undefined`.
  - Editing loads `String(detail.sshPort ?? 22)`.
  - Changing the port clears `sshHostKeyFingerprint` and resets the test status, exactly as `serverIp` does now (`updateField`).
  - `stored` keeps `sshPort`; `keepsStoredConnection` also requires `(form.sshPort.trim() || '22') === stored.sshPort`.

- [ ] **Step 1: Write the failing tests:**
  - `sends the typed SSH port on create and test-connection` — type `10023` → the POST bodies contain `sshPort: '10023'`.
  - `leaves the port out when empty` — POST body has no `sshPort` key.
  - `shows the stored port when editing` — detail with `sshPort: 22` → field shows `22`; saving unchanged sends `'22'` and keeps the password optional.
  - `changing the port asks for a new connection test` — after a verified test, editing the port clears the fingerprint and makes the password required again.
- [ ] **Step 2: Run** `cd frontend && npx vitest run src/app/ApplicationsPage.form.test.tsx` — expect FAIL.
- [ ] **Step 3: Implement** the changes listed above.
- [ ] **Step 4: Run** `npx vitest run` and `npx tsc --noEmit` — all PASS.
- [ ] **Step 5: Commit** — `feat: SSH port field on the application form`

### Task 5: Docs and a real check

**Files:**
- Modify: `docs/ARCHITECTURE.md` (where SSH connections are described: port per application, default 22, part of the cache key)
- Modify: `docs/HANDOVER.md` (done / left: Windows mode is next)

- [ ] **Step 1: Update both docs** in a few lines each.
- [ ] **Step 2: Full check** — `cd backend && ./gradlew build` and `cd frontend && npx vitest run && npx tsc --noEmit`; record the outputs.
- [ ] **Step 3: Manual check on staging** (by the user, after deploy): the existing Windows app at `192.16.0.153` still shows port 22 and Stop/Start still works; a Linux app is unaffected.
- [ ] **Step 4: Commit** — `docs: SSH port per application`

**Undo:** revert the commits. The V3 column can stay (it is ignored by older code, and SQLite ignores an extra defaulted column); if it must go, a forward migration rebuilds `applications` without it — never edit V3 after it has run. After rolling back the code, applications saved with a port other than 22 connect to 22 again, so their start, stop and logs fail (no password leaks: the host key will not match) until the port is restored.
