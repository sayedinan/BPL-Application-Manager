# Windows Part 3: Script Checks and OS Detection Implementation Plan

> **Revision 2026-12-03: why.** Part 2 dropped `-EncodedCommand`: Defender kills it for some lengths. The parse check now uses Part 2's stdin mechanism, with the fixed `powershell -NoProfile -NonInteractive -Command -` and a one-line wrapper on stdin. The length-related test was replaced by a command-line safety test. Everything else is unchanged.

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:**
- PowerShell scripts are syntax-checked on the target server before saving: parse only, never run.
- cmd scripts get basic local checks that only warn.
- Test Connection reports whether the server is Linux or Windows, and the form warns when the script type does not match.

**Architecture:**
- `PowerShellSyntaxCheck` sends `ScriptCommand.WINDOWS_COMMAND` over a one-off SSH session. Stdin carries a one-line parse wrapper with the user's script inside as base64. It calls `[System.Management.Automation.Language.Parser]::ParseInput` and answers between two marker lines.
- `CmdScriptCheck` is pure text analysis.
- `ServerOsProbe` runs `uname -s`, then `cmd /c ver`, on the Test Connection session.
- The controller's `validateScripts` decides per type: refuse, warn or pass.
- The form compares `serverOs` with the chosen script type and only shows a note.

**Tech Stack:** Spring Boot 3 / Java 25, JSch, Apache MINA sshd (tests); React + TypeScript + Vitest.

**Spec:** conversation decisions of 2026-12-03, Windows plan Part 3. Depends on Part 2: `ScriptCommand.windowsRun`, `WINDOWS_COMMAND`, `cleanOutput`, the 4-arg `SshConnection.runScriptWithTimeout(session, command, stdin, timeoutMs)`, `LocalWindowsShell.run(Run, …)` and `ScriptCommandTest.assertSafeCommandLine`.

## Global Constraints

**Save results per type:**
- `BASH`: unchanged (ShellCheck).
- `POWERSHELL`:
  - Any parse error in start, stop or log → 400, code `POWERSHELL_SYNTAX_FAILED`, `details` = the findings. Each finding is `{"script": "start|stop|log", "line": "<n>", "message": "<text>"}`; all values are strings, in script order then line order.
  - The detail text, exactly: `PowerShell syntax error in the <script> script at line <n>: <message>` for the first finding, followed by ` (and <N> more)` when there are N further findings. The form shows this text.
  - If nothing could be checked, or some script could not be checked, and there are no findings: save with exactly `PowerShell scripts could not be checked on the server: saved without checking.`
  - Everything parses → empty 200, no warning.
- `CMD`: never refused by a check. Always saved with the warning `cmd scripts get only basic checks: saved.`. When there are findings, add ` Possible problems: ` + the first 5 findings joined with `; ` + (`; and <N> more` if more) + `.`.
- The Part 1 text `PowerShell and cmd scripts are not checked yet: saved without checking.` is removed. The warning toast stays as it is.

**"Could not be checked"** covers: blank fingerprint, null password, sign-in failure, timeout, a non-zero exit, or missing markers.
- With a blank fingerprint or a null password, **no connection is attempted**, so a password is never sent to an unpinned server.
- After the first script that could not be checked, the remaining scripts are skipped.

**Login used for the check:**
- On create: the request's address, port, user, password and fingerprint.
- On update: the new address, port and user; the request password if not blank, else the stored one decrypted (if decryption fails, the password is null); the request fingerprint if not blank, else the stored one.
- The existing "address or port changed: enter the password again" rule still runs first. Move `ApplicationInput.requireFingerprintShape(newFingerprint)` above the check.
- The login is built only for `POWERSHELL`.

**Limits:** connect uses `openUncached` (10 s) and always disconnects. `CHECK_TIMEOUT_MS = 20_000` per script. No length limit.

**cmd findings, exact texts.** Lines are 1-based. Skip lines that, after trimming and an optional `@`, start with `rem` (followed by a space or the end of the line) or `::`. `^` escapes the next character. `"` toggles quoting, and quoting resets at each line end. Only parentheses outside quotes count.
- `<script> script line <n>: ")" has no matching "("`
- `<script> script line <n>: "(" is never closed` (at the line of the unclosed `(`)
- `<script> script line <n>: %~dp0 and %0 point to a temporary copy of the script, not to its usual folder` (regex `(?i)%(~[a-z]*)?0`, once per line)
- `<script> script line <n>: "pause" is not needed: it does not wait here and only adds "Press any key to continue" to the output` (regex `(?i)(^|[&|(])\s*@?pause(\s|$)` on the trimmed line)

**OS detection:**
- After a successful sign-in in Test Connection, run `uname -s` (10 s).
  - Exit 0 with a non-empty first line: `MINGW*`, `MSYS*` or `CYGWIN*` (case-insensitive) → `WINDOWS`; anything else → `LINUX`.
  - Otherwise run `cmd /c ver` (10 s): exit 0 and output containing `windows` (case-insensitive) → `WINDOWS`, else `UNKNOWN`.
- Any exception → `UNKNOWN`; the probe never fails Test Connection.
- The response for status `OK` gains `"serverOs": "LINUX" | "WINDOWS" | "UNKNOWN"`. `CONFIRM_HOST_KEY` responses do not change. The `TEST_CONNECTION` audit detail does not change.

**Form notes, exact texts.** Shown directly under the Script type select:
- WINDOWS + Bash: `This server runs Windows, but the script type is Bash.`
- LINUX + PowerShell: `This server runs Linux or Unix, but the script type is PowerShell.`
- LINUX + cmd: `This server runs Linux or Unix, but the script type is cmd.`
- Nothing for a match, `UNKNOWN` or no test.
- The note never changes the script type.

**Not changed:** no new audit action (`AuditWriter.ALLOWED_ACTIONS` stays the same), no migration, and the parse-check command never runs the script.

## Parse-check template (pinned)

Same rules as Part 2's templates: write it as a Java text block with no indentation of its own, and `ScriptCommand.windowsRun` joins the lines with one space and appends `\n`. In the Java text block write `'\\s+'`; there are no other backslashes.
```powershell
try { [Console]::OutputEncoding = New-Object Text.UTF8Encoding $false } catch { };
$s = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('{SCRIPT}'));
$t = $null; $e = $null;
$null = [Management.Automation.Language.Parser]::ParseInput($s, [ref]$t, [ref]$e);
'WATCHTOWER-PARSE-BEGIN';
foreach ($x in $e) { 'ERROR ' + $x.Extent.StartLineNumber + ' ' + ($x.Message -replace '\s+', ' ') };
'WATCHTOWER-PARSE-END';
exit 0
```
- `PowerShellSyntaxCheck.command(script)` = `ScriptCommand.windowsRun(PARSE_TEMPLATE, script)`, with `{SCRIPT}` = base64(UTF-8(script)).
- The command line is `WINDOWS_COMMAND`; nothing encoded goes on it. The explicit `exit 0` keeps the exit code well-defined under `-Command -`.

## Review Focus

1. **Parsing never runs the script**: `PowerShellSyntaxCheckWindowsTest.theCheckNeverRunsTheScript`. Fails if the check executes the script (a marker file appears).
2. **A syntax error refuses the save, with the line**:
   - `ApplicationConflictAndWarningTest.powershellSyntaxErrorsRefuseTheSave` fails if the app is saved or the line is missing.
   - `PowerShellSyntaxCheckWindowsTest.aRealParseErrorHasItsLine` fails if the line number or message is not read from real PowerShell.
3. **An unreachable server or missing login warns and never refuses; no password goes to an unpinned server**: `powershellCheckUnavailableSavesWithAWarning`, `PowerShellSyntaxCheckTest.withoutAFingerprintNothingIsSent`. Fails if `openUncached` is called with a blank fingerprint, or if the save is refused.
4. **Update checks with the stored login**: `theUpdateChecksWithTheStoredLogin`. Fails if the check uses the request's blank password or fingerprint.
5. **The password never appears in text**: `ServerLoginTest.toStringHidesThePassword`. Fails with the default record `toString`.
6. **cmd findings only warn**: `CmdScriptCheckTest` and `cmdScriptsGetBasicChecksOnly`. Fails if any cmd script gets a 400.
7. **OS detection never breaks Test Connection**: the existing `testConnectionUsesThePort` (its server has no command support) now also asserts `serverOs` `UNKNOWN` and status `OK`. Fails if a probe error escapes.
8. **Nothing encoded on the command line**: `PowerShellSyntaxCheckTest.theCheckCommandLineIsFixed`. It uses `ScriptCommandTest.assertSafeCommandLine` and fails if base64 of 100 or more characters, `-EncodedCommand` (or any `-e…`), or any character other than letters, space and `-` reaches the check's command line.
9. **The note never changes the type**: the frontend test `the server OS note never changes the script type`.

---

### Task 1: OS detection at Test Connection

**Files:**
- Create: `backend/src/main/java/com/watchtower/admin/application/ServerOs.java` (`enum ServerOs { LINUX, WINDOWS, UNKNOWN }`)
- Create: `backend/src/main/java/com/watchtower/admin/application/ServerOsProbe.java`
- Modify: `ApplicationController.testConnection`. In the OK branch:
  - keep the `openUncached` session;
  - run `ServerOsProbe.detect`;
  - disconnect in `finally`;
  - `ok.put("serverOs", os.name())`.
- Test: `backend/src/test/java/com/watchtower/admin/application/ServerOsProbeTest.java`, `ApplicationEndpointsTest.java`

**Interfaces:**
```java
final class ServerOsProbe {
    static final int PROBE_TIMEOUT_MS = 10_000;
    static ServerOs detect(SshConnection ssh, Session session);   // never throws; uses the 3-arg runScriptWithTimeout
    static ServerOs fromUname(SshConnection.SshResult result);    // LINUX, WINDOWS or null (no answer)
    static boolean isWindowsVer(SshConnection.SshResult result);
}
```

- [ ] **Step 1: Write the failing tests**
  - `ServerOsProbeTest`: `Linux\n`/0 → LINUX; `Darwin\n`/0 → LINUX; `MINGW64_NT-10.0-14393\n`/0 → WINDOWS; empty/1 → null; `\r\nMicrosoft Windows [Version 10.0.14393]\r\n`/0 → true; `ver: not found`/127 → false.
  - `ApplicationEndpointsTest.testConnectionReportsTheServerOs`: two MINA servers with a command factory.
    - One answers `uname -s` with `Linux\n` → `serverOs` `LINUX`.
    - The other answers `uname -s` with exit 127 and `cmd /c ver` with the ver text → `WINDOWS`.
  - Extend `testConnectionUsesThePort` → `serverOs` is `UNKNOWN`, status `OK`, and the audit JSON stays strict as today.
- [ ] **Step 2: Run** `cd backend && ./gradlew test --tests '*ServerOsProbeTest*' --tests '*ApplicationEndpointsTest*'`. Expect FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the focused tests. Expect PASS.

### Task 2: PowerShell syntax check on the server

**Files:**
- Create: `backend/src/main/java/com/watchtower/admin/application/ServerLogin.java`
- Create: `backend/src/main/java/com/watchtower/admin/application/PowerShellSyntaxCheck.java`
- Modify: `ApplicationController.java`:
  - New field `private PowerShellSyntaxCheck powershellCheck`, set in the constructor to `new PowerShellSyntaxCheck(sshConnection)`. Tests replace it like `shellCheck`.
  - `validateScripts` new signature.
  - `createApplication` and `doUpdate` build the login.
- Modify: `backend/src/main/java/com/watchtower/admin/common/ErrorCode.java` (`POWERSHELL_SYNTAX_FAILED = "POWERSHELL_SYNTAX_FAILED"`), `common/GlobalExceptionHandler.java` (a handler like `handleShellCheckFailed`: `withDetails(problem(BAD_REQUEST, POWERSHELL_SYNTAX_FAILED, ex.getMessage()), ex.getFindings())`)
- Test: `PowerShellSyntaxCheckTest.java`, `PowerShellSyntaxCheckWindowsTest.java` (`@EnabledOnOs(OS.WINDOWS)`, uses Part 2's `LocalWindowsShell`), `ServerLoginTest.java`, `ApplicationConflictAndWarningTest.java`, `common/ErrorResponseContractTest.java`, `ApplicationEndpointsTest.java`

**Interfaces:**
```java
record ServerLogin(String host, int port, String user, String password, String fingerprint) {
    @Override public String toString(); // host:port user only, never the password
}
public class PowerShellSyntaxCheck {
    static final int CHECK_TIMEOUT_MS = 20_000;
    PowerShellSyntaxCheck(SshConnection ssh);
    record Result(List<Map<String, String>> findings, boolean allChecked) {}
    Result check(ServerLogin login, String startScript, String stopScript, String logScript);
    static ScriptCommand.Run command(String script);            // windowsRun(PARSE_TEMPLATE, script)
    static List<Map<String, String>> readFindings(String scriptName, SshConnection.SshResult result); // null = not a complete answer
    public static class SyntaxErrorException extends RuntimeException {  // message = the exact detail text
        public SyntaxErrorException(List<Map<String, String>> findings);
        public List<Map<String, String>> getFindings();
    }
}
// ApplicationController
private String validateScripts(ScriptType type, ServerLogin login, HttpServletRequest req,
                               String startScript, String stopScript, String logScript);
```
- `check` runs each script with `ssh.runScriptWithTimeout(session, run.command(), run.stdin(), CHECK_TIMEOUT_MS)` (the 4-arg overload; mocks stub that one).
- `readFindings`:
  - It runs `ScriptCommand.cleanOutput(POWERSHELL, stdout)` first.
  - It needs exit 0 and a `WATCHTOWER-PARSE-BEGIN` line before a `WATCHTOWER-PARSE-END` line.
  - Lines in between matching `ERROR <digits> <message>` become findings; other lines are ignored.
- Never log the findings, the scripts or `stdin`.

- [ ] **Step 1: Write the failing tests**
  - `PowerShellSyntaxCheckTest`:
    - `readsFindingsBetweenTheMarkers`: BOM, CRLF, two errors → two maps with the exact keys and values.
    - `noMarkersMeansNotChecked`: `powershell: command not found`/127 → null; markers with exit 1 → null.
    - `withoutAFingerprintNothingIsSent`: a mock `SshConnection` with a blank fingerprint or a null password → `allChecked` false, `openUncached` never called.
    - `anUnreachableServerMeansNotChecked`: `openUncached` throws → `allChecked` false.
    - `aTimeoutSkipsTheRest`: the start check (4-arg) returns -1 → the stop and log checks are not run.
    - `theCheckCommandLineIsFixed`: for scripts of 1 and 10,000 ASCII characters and 600 × `ğ`:
      - `command(s).command()` equals `ScriptCommand.WINDOWS_COMMAND` and passes `ScriptCommandTest.assertSafeCommandLine`;
      - `command(s).stdin()` matches `^[\x20-\x7E]+\n$`;
      - the base64 between `FromBase64String('` and `')` decodes (UTF-8) to `s`.
  - `PowerShellSyntaxCheckWindowsTest` (through `LocalWindowsShell.run(command(s), false, Map.of())`, then `readFindings`):
    - `aRealParseErrorHasItsLine`: `"Write-Output ok\nif ($x) {"` → one finding, line `2`, non-empty message.
    - `validScriptsHaveNoFindings`.
    - `theCheckNeverRunsTheScript`: `New-Item -ItemType File -Path '<tempdir>\ran.txt'` → no findings, and the file does not exist.
    - `worksUnderThePowerShellDefaultShell`: the parse-error case with `powershellDefaultShell = true` gives the same finding.
  - `ServerLoginTest.toStringHidesThePassword`.
  - `ApplicationConflictAndWarningTest` (with `powershellCheck` mocked through `ReflectionTestUtils`):
    - `powershellSyntaxErrorsRefuseTheSave`: throws `SyntaxErrorException` with the exact detail text including ` (and 1 more)`; `applications.save` is never called.
    - `powershellCheckUnavailableSavesWithAWarning`: exact text.
    - `powershellScriptsThatParseSaveWithoutAWarning`: empty 200.
    - `theUpdateChecksWithTheStoredLogin`: an update without password or fingerprint → `ServerLogin` carries the decrypted stored password (cipher mock) and the stored fingerprint.
    - Update Part 1's `powershellScriptsSkipShellCheck`: still no ShellCheck call and no `SHELLCHECK_UNAVAILABLE` audit, but now the new PowerShell warning or the new cmd text.
  - `ErrorResponseContractTest.powershellSyntaxFailureHasCodeAndDetails`, like the SHELLCHECK case at line ~159.
  - `ApplicationEndpointsTest`: before each test, replace `powershellCheck` on the controller target (`AopTestUtils.getUltimateTargetObject`) with a mock that returns `Result(List.of(), false)`. The Part 1 tests then stay fast (the TEST-NET address would otherwise wait 10 s).
- [ ] **Step 2: Run** the focused classes. Expect FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the focused tests (the Windows tests must run on the dev machine). Expect PASS.

### Task 3: cmd basic checks

**Files:**
- Create: `backend/src/main/java/com/watchtower/admin/application/CmdScriptCheck.java`
- Modify: `ApplicationController.validateScripts` (CMD branch)
- Test: `backend/src/test/java/com/watchtower/admin/application/CmdScriptCheckTest.java`, `ApplicationConflictAndWarningTest.java`

**Interfaces:**
```java
final class CmdScriptCheck {
    static final int MAX_FINDINGS_SHOWN = 5;
    static List<String> findings(String scriptName, String script);              // exact texts from Global Constraints
    static String warning(String startScript, String stopScript, String logScript); // never null
}
```

- [ ] **Step 1: Write the failing tests** (`CmdScriptCheckTest`):
  - `balancedParenthesesGiveNoFinding`: `if exist x (\n  echo "("\n)`.
  - `aClosingParenthesisWithoutAnOpeningOneIsReported`: line 2.
  - `anUnclosedParenthesisIsReportedAtItsLine`.
  - `escapedParenthesesAndRemarksAreIgnored`: `echo ^(x`, `rem (`, `REM(`, `:: (`, `@rem (`.
  - `percentZeroIsReported`: `cd /d %~dp0`, `%0`; `%10` is not.
  - `pauseIsReported`: `pause`, `@PAUSE`, `echo x & pause`; not `echo pause`.
  - `warningTextIsExact`: no findings; and 7 findings → 5 shown plus `; and 2 more`.
  - Plus `ApplicationConflictAndWarningTest.cmdScriptsGetBasicChecksOnly`: a CMD create with an unbalanced `(` → 200 with the exact warning; no SSH and no ShellCheck call.
- [ ] **Step 2: Run** the focused tests. Expect FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the focused tests, then `./gradlew test` once.

### Task 4: Server OS note in the form (frontend; can run in parallel with Tasks 1–3)

**Files:**
- Modify: `frontend/src/app/applications/types.ts` (`export type ServerOs = 'LINUX' | 'WINDOWS' | 'UNKNOWN'`)
- Create: `frontend/src/app/applications/serverOsWarning.ts` (`export function serverOsWarning(serverOs: ServerOs | null, scriptType: FormState['scriptType']): string | null`)
- Modify: `frontend/src/app/applications/useApplicationForm.ts`:
  - State `serverOs: ServerOs | null`, set from `result.serverOs` when the status is `OK`. Values other than the three become null.
  - Reset to null wherever `testStatus` is reset to `'untested'` and at the start of each test.
  - Exposed as `serverOs`.
- Modify: `frontend/src/app/applications/ApplicationForm.tsx` (under the Script type select: render the text when non-null; small text in the tone the app already uses for warnings; `role="status"`)
- Test: `frontend/src/app/ApplicationsPage.form.test.tsx`

- [ ] **Step 1: Write the failing tests:**
  - `warns when a Windows server has a Bash script type`.
  - `warns when a Linux server has a PowerShell or cmd script type` (both exact texts).
  - `shows no note for a match, UNKNOWN or before a test`.
  - `the note goes away when the address changes`.
  - `the server OS note never changes the script type`: after a WINDOWS answer the select still shows Bash, and the POST sends `'BASH'`.
- [ ] **Step 2: Run** `cd frontend && npx vitest run src/app/ApplicationsPage.form.test.tsx`, from the `d:\` path in PowerShell. Expect FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `npx vitest run` and `npx tsc --noEmit`. Expect PASS.

### Task 5: Docs and full check

**Files:**
- Modify: `docs/ARCHITECTURE.md` (`application` row: PowerShell parsed on the server through the same stdin mechanism as running, cmd basic checks, `serverOs` from Test Connection)
- Modify: `docs/HANDOVER.md` (Latest: Part 3 done; Next: Part 4 guide; mention the known gap below)

- [ ] **Step 1: Update both docs** in a few lines each, with no IPs or server names.
- [ ] **Step 2: Full check**: backend `./gradlew test` (on Windows) and `./gradlew spotlessJavaCheck` (only the 11 pre-existing failures); frontend `npx vitest run` and `npx tsc --noEmit` from `d:\`. Record the outputs.
- [ ] **Step 3: Manual check**, done by the user on the Windows test server:
  - Test Connection → with Bash selected, the note appears; switching to PowerShell removes it.
  - Save `if ($x) {` → 400 naming the script and line 1.
  - Fix it → saves without a warning.
  - cmd with `pause` → saved, and the warning names `pause`.
  - Afterwards `Get-MpThreatDetection` on the server shows nothing new.

**Known gap (not in this plan):** "PowerShell check unavailable" is not audited, unlike `SHELLCHECK_UNAVAILABLE`. Adding it needs a new entry in `AuditWriter.ALLOWED_ACTIONS`.

**Undo:** restore the touched files. There is no migration and no data change. The `POWERSHELL_SYNTAX_FAILED` code disappears with the revert. The frontend ignores an unknown `serverOs`, so the frontend and backend can be reverted separately.
