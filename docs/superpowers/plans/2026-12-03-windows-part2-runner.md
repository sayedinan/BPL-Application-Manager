# Windows Part 2: Windows Runner Implementation Plan

> **Revision 2026-12-03: why.** Running Task 2 on a Windows 10 dev machine with Defender showed three problems. Defender kills `powershell -EncodedCommand <base64>` for about 1 in 3 script lengths (`!#SLF:CMD_HSTR:General.ML.B`). cmd's 8,191 limit counts the whole line, so the length rule was wrong. The cmd wrapper lacked `$ProgressPreference`. The wrapper now goes to a fixed, plain `powershell ... -Command -` on standard input, and the save-time length limit is removed. Task 1 is unchanged (done).

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** PowerShell and cmd scripts run correctly on Windows servers: stop on the first error, real exit codes, UTF-8 output, no stray `\r` or BOM, whatever the server's default SSH shell is. Bash stays byte-for-byte unchanged.

**Architecture:**
- A pure class `application/ScriptCommand` turns `(ScriptType, script)` into a `Run(command, stdin)` and cleans the output.
- For `POWERSHELL` and `CMD`, the command is always `powershell -NoProfile -NonInteractive -Command -`. The wrapper, with the user's script inside as base64, is written to standard input as one ASCII line, and then stdin is closed.
- `SshConnection` gains an overload that sends stdin. `StartStopFlow` and `LogPollingOrchestrator` send the `Run`, and the log poller cleans the output.
- `SshConnection` collects bytes and decodes them once (Task 1, done).

**Design decisions (2026-12-03):**
- The command line holds only letters, spaces and `-`, so cmd and PowerShell read it the same way. It carries no base64 and no `-EncodedCommand`, which is what Defender's command-line heuristic flags.
- Rejected: a bootstrap that reads `[Console]::In.ReadToEnd()` into a ScriptBlock.
  - It needs `$`, `(` and `[` on the command line. PowerShell, when it is the default shell, would expand `$` and split arguments at `(`.
  - The PowerShell host reads stdin through its own reader, so a `ReadToEnd` started from the first line can miss text already buffered there.
- `-Command -` reads stdin like typed input: a multi-line block waits for an empty line, and an error on one line does not stop the next lines. Sending exactly **one complete line** avoids both.
- The user's script stays base64(UTF-8) **inside the stdin line**.
  - Why: PowerShell decodes stdin with the server's console code page, which we don't know, so stdin must be pure ASCII and on one line. Base64 is the only encoding that meets both without escaping every character.
  - Defender: its detection was on the command line. In every earlier run that Defender did not block, the same wrapper text (inner base64 and `ScriptBlock::Create`) was scanned as script content without a detection.
- There is no save-time length limit. Stdin has no 8,191 limit, and `aLargeScriptRuns` proves it.

**Release:** deploy together with Part 1, never Part 1 alone.

**Tech Stack:** Spring Boot 3 / Java 25, JSch (mwiede), Apache MINA sshd (tests), JUnit 5 `@EnabledOnOs`.

**Spec:** conversation decisions of 2026-12-03, Windows plan Part 2. Builds on `2026-12-03-windows-part1-script-type.md` ("Meaning of each type").

## Global Constraints

- `BASH`: `Run(script exactly as stored, null)`. Nothing is written to stdin; it stays open as today (3-arg `runScriptWithTimeout`). The output is not cleaned (it only gets the decode fix).
- `POWERSHELL` / `CMD` command, exactly: `powershell -NoProfile -NonInteractive -Command -` (`ScriptCommand.WINDOWS_COMMAND`). Never `-EncodedCommand` or any `-e…` abbreviation, and never base64 on the command line.
- `POWERSHELL` / `CMD` stdin is built as follows:
  - Take the pinned template's lines and join them with one space.
  - Replace `{SCRIPT}` with Base64 (standard alphabet, with padding) of the user's script encoded as UTF-8.
  - Append one `\n`.
  - The result is printable ASCII (0x20–0x7E) plus that final `\n`, and nothing else.
  - It is sent as UTF-8 bytes (identical to ASCII), and then stdin is closed (end-of-input).
  - Never log stdin; it contains the script.
- Output of `POWERSHELL` / `CMD`: remove one leading U+FEFF, then replace every `\r\n` with `\n`. Nothing else: no trimming, and a lone `\r` stays.
- Decoding, for all types (Task 1, done): collect up to 4,000,000 bytes, decode once as UTF-8, then cut to 1,000,000 characters. Standard error is still discarded. A timeout still gives exit code -1.
- No save-time length limit, no database migration, no API field, no frontend change. `ApplicationController` is not touched. The Part 1 warning `PowerShell and cmd scripts are not checked yet: saved without checking.` stays until Part 3.
- What CMD now means: the script runs as a **batch file** with `@echo off` (so `%%i` in `for` loops and `%%` for a literal percent sign, as in any .cmd file; write `echo on` to see the commands). `%~dp0` points to the temporary copy.

## Wrapper templates (pinned)

Write each template as a Java text block. Its lines have no indentation of their own and contain no backslashes. `windowsRun` joins the lines with one space. Any change to the templates must keep every test in this plan passing and must update this plan.

**POWERSHELL** (`ScriptCommand.powershellWrapper`):
```powershell
$ErrorActionPreference = 'Stop';
$ProgressPreference = 'SilentlyContinue';
try { [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding $false } catch { };
$global:LASTEXITCODE = 0;
try {
$wtScript = [System.Text.Encoding]::UTF8.GetString([System.Convert]::FromBase64String('{SCRIPT}'));
& ([ScriptBlock]::Create($wtScript))
} catch { exit 1 };
if ($global:LASTEXITCODE -ne 0) { exit $global:LASTEXITCODE };
exit 0
```
What it means:
- An `exit N` in the user's script ends the process with N. PowerShell `catch` does not catch `exit`.
- A thrown error, any error under Stop, or a parse error ends with 1.
- Otherwise the result is the last native exit code if it is not 0, else 0.
- The encoding statement never fails the run (for example when there is no console).
- The line always ends in `exit`, so PowerShell never waits for more input.

**CMD** (`ScriptCommand.cmdWrapper`):
```powershell
$ErrorActionPreference = 'Stop';
$ProgressPreference = 'SilentlyContinue';
try { [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding $false } catch { };
$wtFile = Join-Path ([System.IO.Path]::GetTempPath()) ('watchtower-' + [System.Guid]::NewGuid().ToString('N') + '.cmd');
$wtCode = 1;
try {
$wtScript = [System.Text.Encoding]::UTF8.GetString([System.Convert]::FromBase64String('{SCRIPT}'));
$wtBatch = "@echo off`r`n@chcp 65001 >nul`r`n" + ($wtScript -replace "`r?`n", "`r`n");
[System.IO.File]::WriteAllText($wtFile, $wtBatch, (New-Object System.Text.UTF8Encoding $false));
$ErrorActionPreference = 'Continue';
$global:LASTEXITCODE = 1;
& cmd.exe /d /c $wtFile;
$wtCode = $global:LASTEXITCODE
} catch { $wtCode = 1 } finally { Remove-Item -LiteralPath $wtFile -Force -ErrorAction SilentlyContinue };
exit $wtCode
```
What it means:
- `Continue` around `cmd.exe`: a batch command writing to stderr must not throw.
- PowerShell quotes `$wtFile` when the temp path contains spaces.
- The file is always deleted.

**If a Windows test fails, stop and report; do not change the command or the templates.** This applies when:
- prompt text or echoed input appears in stdout;
- an exit code is lost;
- under the PowerShell default shell, stdin does not reach the inner PowerShell.

## Review Focus

1. **Bash unchanged**: `StartStopFlowTest` existing order check `runScriptWithTimeout(session, script, 120000)` (3-arg), the existing `SshConnectionTest` cases, `ScriptCommandTest.bashIsSentUnchanged`, `LogPollingTest.aBashLogKeepsItsOutputAsItIs`. Fails if Bash scripts or their output are wrapped, trimmed or cleaned, or if Bash gets stdin.
2. **Real exit codes**: `ScriptCommandWindowsTest.powershellExitCodes`. Without the wrapper, `cmd /c exit 4; Write-Output ok` exits 0. Fails if the last native code or an explicit `exit` is lost.
3. **Stop on first error**: `powershellStopsAtTheFirstError`. Without `$ErrorActionPreference='Stop'` it prints `after` and exits 0.
4. **UTF-8 both ways**: `powershellOutputIsUtf8` and `cmdOutputIsUtf8` (the script itself contains `✓ ğüş`, so the base64 inside stdin is exercised too). Without the encoding statement or `chcp 65001`, the text comes back as `?` or mojibake.
5. **Split character** (Task 1, done): `SshConnectionTest.aCharacterSplitAcrossReadsIsKept`.
6. **Nothing encoded on the command line**: `ScriptCommandTest.windowsCommandLineIsFixedAndSafe`, through the shared helper `ScriptCommandTest.assertSafeCommandLine(String)` (Part 3 reuses it). It fails if any of these appears on the command line:
   - `-EncodedCommand` or any `-e…` parameter (regex `(?i)(^|\s)-e`);
   - a run of 100 or more `[A-Za-z0-9+/=]` characters;
   - any character other than letters, space and `-`.
7. **Either default shell**: `worksUnderEitherDefaultShell`. Fails if stdin does not reach the inner PowerShell (empty input would exit 0 with no output), or if the command is read differently by cmd and PowerShell.
8. **Stdin is delivered and closed**: `SshConnectionTest.stdinIsSentAndClosed` (without end-of-input the fake waits and the result is -1), and `doesNotWaitForInput`.
9. **No length limit and no Defender block**: `noLengthIsBlocked` (12 consecutive lengths for each type, covering every base64 alignment) and `aLargeScriptRuns` (about 260 KB).
10. **Temp file always removed**: `cmdTempFileIsDeletedEvenWhenTheScriptFails`. Fails without `finally`, or when the temp path has a space.
11. **No `\r` or BOM in Windows log lines**: `LogPollingTest.aPowerShellLogScriptIsWrappedAndCleaned`. Without cleaning the lines are `\uFEFFone\r` and `two\r`.

---

### Task 1: Decode SSH output once (DONE, staged)

**Files:** `SshConnection.java` (`runScriptWithTimeout`, `drain`), `SshConnectionTest.java` (`aCharacterSplitAcrossReadsIsKept`, `veryLongOutputIsCut` exact). No further work.

### Task 2: `ScriptCommand`, the pure part (rework the unstaged code)

**Files:**
- Modify: `backend/src/main/java/com/watchtower/admin/application/ScriptCommand.java`. Remove `MAX_WINDOWS_COMMAND_CHARS`, `POWERSHELL_PREFIX`, `fitsCommandLine` and `encodedPowerShell`.
- Modify (test helper): `backend/src/test/java/com/watchtower/admin/application/LocalWindowsShell.java`
- Test: `backend/src/test/java/com/watchtower/admin/application/ScriptCommandTest.java` (all systems)
- Test: `backend/src/test/java/com/watchtower/admin/application/ScriptCommandWindowsTest.java` (`@EnabledOnOs(OS.WINDOWS)`; skipped on Linux CI)

**Interfaces:**
- Produces:
  ```java
  public final class ScriptCommand {
      /** stdin null: nothing is written and stdin stays open (BASH). */
      public record Run(String command, String stdin) {}
      public static final String WINDOWS_COMMAND = "powershell -NoProfile -NonInteractive -Command -";
      public static Run build(ScriptType type, String script);
      public static String cleanOutput(ScriptType type, String output);
      static String powershellWrapper(String script); // = windowsRun(POWERSHELL template, script).stdin()
      static String cmdWrapper(String script);
      /** Template lines joined with one space, {SCRIPT} = base64(UTF-8(script)), plus "\n". Part 3 reuses it. */
      static Run windowsRun(String template, String script);
  }
  ```
- `LocalWindowsShell.run(ScriptCommand.Run run, boolean powershellDefaultShell, Map<String,String> extraEnv)` returns `(String stdout, int exit)`:
  - Starts `cmd.exe /c <run.command()>`, or `powershell.exe -NoProfile -c <run.command()>` when the default shell is PowerShell. This mirrors Windows OpenSSH.
  - When `run.stdin()` is not null, a daemon thread writes it as UTF-8 and closes the process's stdin, as JSch does after the last byte. When it is null, stdin stays open, as JSch does with no input.
  - Standard error is discarded. Stdout bytes are decoded as UTF-8 and passed through `cleanOutput(POWERSHELL, …)`.
  - Limit 60 s; on timeout the process is killed and the exit is -1.

- [ ] **Step 1: Write the failing tests**
  - `ScriptCommandTest`:
    - `bashIsSentUnchanged`: scripts with quotes, `%`, `&`, non-ASCII and `\r\n`. `build` returns `command` equal to the script and `stdin` null, and `cleanOutput(BASH, "a\r\n")` is `"a\r\n"`.
    - `windowsCommandLineIsFixedAndSafe`:
      - Scripts: `TRICKY`, `""`, 10,000 × `a`, 3,000 × `ğ`.
      - For both types, `command` equals `WINDOWS_COMMAND` and passes `static void assertSafeCommandLine(String)`.
      - The helper asserts `^[A-Za-z -]+$`, no match for `(?i)(^|\s)-e`, and no `[A-Za-z0-9+/=]{100,}`.
    - `stdinIsOneAsciiLine`: for `TRICKY` (`'`, `"`, `` ` ``, `$`, `\n`, `\r\n`, a tab, a line starting with `'@`, and `ğüş✓`), both types, `stdin` matches `^[\x20-\x7E]+\n$`.
    - `theScriptRoundTrips`: take the text between `FromBase64String('` and `')` in `stdin`; decoding it as UTF-8 gives `TRICKY`, for both types.
    - `theWrappersArePinned`: `powershellWrapper("x")` and `cmdWrapper("x")` equal the pinned display lines (copied into the test) joined with one space, with `{SCRIPT}` → `eA==`, plus `"\n"`.
    - `windowsOutputIsCleaned`: `"\uFEFFa\r\nb\r\n"` becomes `"a\nb\n"`; a BOM in the middle and a lone `\r` stay.
  - `ScriptCommandWindowsTest`: everything goes through `LocalWindowsShell` with `build(...)` and the cmd default shell, unless stated otherwise.
    - `powershellExitCodes`: `exit 7` → 7; `Write-Output hi` → 0 and `"hi\n"`; `throw 'x'` → 1; `cmd /c exit 5` → 5; `cmd /c exit 4; Write-Output ok` → 4; `cmd /c exit 5; exit 0` → 0.
    - `powershellStopsAtTheFirstError`: `Get-Item 'C:\wt-does-not-exist'; Write-Output after` → exit 1, output without `after`.
    - `powershellOutputIsUtf8`: `Write-Output 'Grüße ✓ ğüş'` → exactly `"Grüße ✓ ğüş\n"`.
    - `aNativeProgramWritingToStderrKeepsItsExitCode`: `cmd /c "echo warn 1>&2"` → 0. If this fails, stop and report; do not change the wrapper.
    - `cmdRunsMultiLineScripts`: `"echo one\necho two\r\nexit /b 3"` → exactly `"one\ntwo\n"`, exit 3 (no prompt or echoed input).
    - `cmdOutputIsUtf8`: `echo Grüße ✓` → `"Grüße ✓\n"`.
    - `cmdTempFileIsDeletedEvenWhenTheScriptFails`: `TMP` and `TEMP` point to a `@TempDir` subfolder named `with space`; run `exit /b 2` → 2. Afterwards no `watchtower-*.cmd` is left in it.
    - `worksUnderEitherDefaultShell`: under both shells, `Write-Output hi` → `"hi\n"` and 0, and `exit 7` → non-zero (a PowerShell default shell turns it into 1).
    - `doesNotWaitForInput`: under both shells, `$null = [Console]::In.ReadToEnd(); Write-Output hi` → `"hi\n"` within 30 s (`assertTimeoutPreemptively`).
    - `noLengthIsBlocked`: for pad 0..11, PowerShell `"Write-Output 'x'\n#" + "a".repeat(pad)` and CMD `"echo x\nrem " + "a".repeat(pad)` → exit 0 and `"x\n"` each time. Fails if Defender blocks some lengths.
    - `aLargeScriptRuns`: PowerShell `Write-Output 'x'` plus 20,000 × `"\n# aaaaaaaaaa"`; CMD `echo x` plus 20,000 × `"\nrem aaaaaaaaaa"` → exit 0 and `"x\n"`.
- [ ] **Step 2: Run** `cd backend && ./gradlew test --tests '*ScriptCommand*'` on the Windows dev machine. Expect FAIL (`Run` and `WINDOWS_COMMAND` don't exist yet).
- [ ] **Step 3: Implement** `ScriptCommand` and update `LocalWindowsShell`.
- [ ] **Step 4: Run** the focused tests. Expect PASS. The Windows tests must actually run, not be skipped. Record their timings, and record any Defender detection (`Get-MpThreatDetection`) raised during the run.

### Task 3: Send stdin over SSH, and use `Run` when running

**Files:**
- Modify: `backend/src/main/java/com/watchtower/admin/ssh/SshConnection.java`
- Modify: `backend/src/main/java/com/watchtower/admin/application/StartStopFlow.java` (`runScript`)
- Modify: `backend/src/main/java/com/watchtower/admin/log/LogPollingOrchestrator.java` (send the `Run`; before `storeResult`, replace the output with `ScriptCommand.cleanOutput(type, result.stdout)`, keeping the exit code)
- Test: `SshConnectionTest.java`, `StartStopFlowTest.java`, `backend/src/test/java/com/watchtower/admin/log/LogPollingTest.java`

**Interfaces:**
- `SshConnection`:
  ```java
  public SshResult runScriptWithTimeout(Session session, String script, int timeoutMs);               // = (session, script, null, timeoutMs)
  public SshResult runScriptWithTimeout(Session session, String command, String stdin, int timeoutMs);
  ```
  - `stdin == null`: `ch.setInputStream(null)`, exactly as today.
  - Otherwise: before `connect()`, `ch.setInputStream(new ByteArrayInputStream(stdin.getBytes(UTF_8)))`. JSch's exec thread copies the stream and sends end-of-input when it ends. The copy runs off the caller's thread, so a server that never reads cannot block outside the timeout loop.
  - **Pre-agreed fallback:** if `stdinIsSentAndClosed` shows no end-of-input, use `ch.getOutputStream()` (taken before `connect()`), then write, flush and `close()` right after `connect()`, and report the change.
- Callers (both): `Run run = ScriptCommand.build(app.getScriptType(), script)`. Then `run.stdin() == null ? ssh.runScriptWithTimeout(session, run.command(), T) : ssh.runScriptWithTimeout(session, run.command(), run.stdin(), T)`. The 3-arg call for Bash keeps the existing mocks and the order check valid.

- [ ] **Step 1: Write the failing tests**
  - `SshConnectionTest.stdinIsSentAndClosed`: a new FakeScript case `echo-stdin` keeps the stream from `setInputStream`, reads it to the end, writes the bytes back to stdout and exits 0. `runScriptWithTimeout(connect(), "echo-stdin", "h\u00e9llo\n", 5_000)` → stdout `"h\u00e9llo\n"`, exit 0.
  - `StartStopFlowTest.aPowerShellAppSendsTheWrappedScript`: an app with `POWERSHELL` → `runScriptWithTimeout(session, WINDOWS_COMMAND, build(POWERSHELL, script).stdin(), 120000)`, and the 3-arg overload is never called. The existing Bash order test stays as it is.
  - `LogPollingTest.aPowerShellLogScriptIsWrappedAndCleaned`: the 4-arg mock returns `"\uFEFFone\r\ntwo\r\n"` with exit 0 → stored lines `one` and `two`. The command and stdin sent equal `build(POWERSHELL, logScript)`.
  - `LogPollingTest.aBashLogKeepsItsOutputAsItIs`: `"a\r\n"` → stored line `a\r`.
- [ ] **Step 2: Run** the three test classes. Expect FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** the focused tests, then `./gradlew test` once.

### Task 4: Docs and full check

**Files:**
- Modify: `docs/ARCHITECTURE.md`. In the `application` row, say how each type runs:
  - `ScriptCommand`; Bash as it is.
  - PowerShell/cmd: the fixed command `powershell -NoProfile -NonInteractive -Command -`, with the one-line wrapper on stdin and the script as base64 inside it.
  - No length limit.
  - Add `ssh` output decoding and the stdin overload if `ssh` has a row.
- Modify: `docs/HANDOVER.md`. Latest: Part 2 done; Parts 1 and 2 deploy together; `-EncodedCommand` is ruled out (Defender). Next: Part 3.

- [ ] **Step 1: Update both docs** in a few lines each, with no IP addresses or server names.
- [ ] **Step 2: Full check.**
  - `cd backend && ./gradlew test` on the Windows dev machine (the Windows tests run there), then `./gradlew spotlessJavaCheck`.
  - Only the 11 files that failed before may fail.
  - Do not run `spotlessApply` across the project; format only the files this plan touches.
  - Record the outputs.
- [ ] **Step 3: Manual check**, done by the user on the Windows test server (local or staging):
  - Set the test app to PowerShell with start `Start-Service <svc>`, stop `Stop-Service <svc>`, log `Get-Content -Path <log> -Tail 50 -Encoding UTF8`. Start and Stop confirm.
  - Log lines have no stray characters, and a non-ASCII log line shows correctly.
  - Stop with `Stop-Service DoesNotExist` → Stop fails. Stop with `exit 3` → Stop fails.
  - A start script longer than 10 KB (padded with `#` comment lines) still runs.
  - Repeat with Script type cmd: start `net start <svc>`, a two-line stop script.
  - Afterwards `Get-MpThreatDetection` on the server shows nothing new.

**Known gaps (not in this plan):**
- A timed-out cmd run can leave `watchtower-*.cmd` in the account's temp folder.
- A PowerShell default shell turns non-zero exit codes into 1; only zero versus non-zero matters here.
- Only Windows PowerShell 5.1 is tested.

**Undo:** restore the touched files. There is no migration and no data change. If Part 2 is undone, Part 1 must not be deployed either.
