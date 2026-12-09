package com.watchtower.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class ScriptCommandTest {

    private static final String[] POWERSHELL_LINES = {
        "$ErrorActionPreference = 'Stop';",
        "$ProgressPreference = 'SilentlyContinue';",
        "try { [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding $false } catch { };",
        "$global:LASTEXITCODE = 0;",
        "try {",
        "$wtScript = [System.Text.Encoding]::UTF8.GetString([System.Convert]::FromBase64String('{SCRIPT}'));",
        "& ([ScriptBlock]::Create($wtScript))",
        "} catch { exit 1 };",
        "if ($global:LASTEXITCODE -ne 0) { exit $global:LASTEXITCODE };",
        "exit 0"
    };

    private static final String[] CMD_LINES = {
        "$ErrorActionPreference = 'Stop';",
        "$ProgressPreference = 'SilentlyContinue';",
        "try { [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding $false } catch { };",
        "$wtFile = Join-Path ([System.IO.Path]::GetTempPath()) ('watchtower-' + [System.Guid]::NewGuid().ToString('N') + '.cmd');",
        "$wtCode = 1;",
        "try {",
        "$wtScript = [System.Text.Encoding]::UTF8.GetString([System.Convert]::FromBase64String('{SCRIPT}'));",
        "$wtBatch = \"@echo off`r`n@chcp 65001 >nul`r`n\" + ($wtScript -replace \"`r?`n\", \"`r`n\");",
        "[System.IO.File]::WriteAllText($wtFile, $wtBatch, (New-Object System.Text.UTF8Encoding $false));",
        "$ErrorActionPreference = 'Continue';",
        "$global:LASTEXITCODE = 1;",
        "& cmd.exe /d /c $wtFile;",
        "$wtCode = $global:LASTEXITCODE",
        "} catch { $wtCode = 1 } finally { Remove-Item -LiteralPath $wtFile -Force -ErrorAction SilentlyContinue };",
        "exit $wtCode"
    };

    private static String pinned(String[] lines) {
        return String.join(" ", lines).replace("{SCRIPT}", "eA==") + "\n";
    }

    private static final String TRICKY = "it's \"q\" `t` $x\nline2\r\nline3\ttab\n'@\n\u011f\u00fc\u015f\u2713";

    private static final ScriptType[] WINDOWS = {ScriptType.POWERSHELL, ScriptType.CMD};

    static void assertSafeCommandLine(String command) {
        assertThat(command).matches("^[A-Za-z -]+$");
        assertThat(Pattern.compile("(?i)(^|\\s)-e").matcher(command).find()).isFalse();
        assertThat(Pattern.compile("[A-Za-z0-9+/=]{100,}").matcher(command).find())
                .isFalse();
    }

    @Test
    void theCommandLineCheckRejectsEncodedCommandsAndLongBase64() {
        assertThatThrownBy(() -> assertSafeCommandLine("powershell -EncodedCommand abc"))
                .isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> assertSafeCommandLine("powershell " + "A".repeat(120)))
                .isInstanceOf(AssertionError.class);
    }

    @Test
    void bashIsSentUnchanged() {
        String s = "echo 'a' \"b\" 100% & \u00fc\u00e9 \u2713\r\nls";
        ScriptCommand.Run run = ScriptCommand.build(ScriptType.BASH, s);
        assertThat(run.command()).isEqualTo(s);
        assertThat(run.stdin()).isNull();
        assertThat(ScriptCommand.cleanOutput(ScriptType.BASH, "a\r\n")).isEqualTo("a\r\n");
    }

    @Test
    void windowsCommandLineIsFixedAndSafe() {
        for (String script : new String[] {TRICKY, "", "a".repeat(10_000), "\u011f".repeat(3_000)}) {
            for (ScriptType t : WINDOWS) {
                String command = ScriptCommand.build(t, script).command();
                assertThat(command).isEqualTo(ScriptCommand.WINDOWS_COMMAND);
                assertSafeCommandLine(command);
            }
        }
    }

    @Test
    void stdinIsOneAsciiLine() {
        for (ScriptType t : WINDOWS) {
            assertThat(ScriptCommand.build(t, TRICKY).stdin()).matches("^[\\x20-\\x7E]+\n$");
        }
    }

    @Test
    void theScriptRoundTrips() {
        for (ScriptType t : WINDOWS) {
            String stdin = ScriptCommand.build(t, TRICKY).stdin();
            String marker = "FromBase64String('";
            int start = stdin.indexOf(marker) + marker.length();
            String inner = stdin.substring(start, stdin.indexOf("')", start));
            assertThat(new String(Base64.getDecoder().decode(inner), StandardCharsets.UTF_8))
                    .isEqualTo(TRICKY);
        }
    }

    @Test
    void theWrappersArePinned() {
        assertThat(ScriptCommand.powershellWrapper("x")).isEqualTo(pinned(POWERSHELL_LINES));
        assertThat(ScriptCommand.cmdWrapper("x")).isEqualTo(pinned(CMD_LINES));
    }

    @Test
    void windowsOutputIsCleaned() {
        assertThat(ScriptCommand.cleanOutput(ScriptType.POWERSHELL, "\uFEFFa\r\nb\r\n"))
                .isEqualTo("a\nb\n");
        assertThat(ScriptCommand.cleanOutput(ScriptType.CMD, "\uFEFFa\r\nb\r\n"))
                .isEqualTo("a\nb\n");
        assertThat(ScriptCommand.cleanOutput(ScriptType.CMD, "a\uFEFFb\rc")).isEqualTo("a\uFEFFb\rc");
    }
}
