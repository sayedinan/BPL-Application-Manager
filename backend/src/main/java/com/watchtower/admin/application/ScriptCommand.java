package com.watchtower.admin.application;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Turns a script and its {@link ScriptType} into what is sent over SSH: a command line and,
 * for Windows types, a single ASCII line of PowerShell on stdin (no base64 on the command line).
 */
public final class ScriptCommand {

    /** stdin null: nothing is written and stdin stays open (BASH). */
    public record Run(String command, String stdin) {}

    public static final String WINDOWS_COMMAND = "powershell -NoProfile -NonInteractive -Command -";

    private static final String POWERSHELL_TEMPLATE = """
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
            """;

    private static final String CMD_TEMPLATE = """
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
            """;

    private ScriptCommand() {}

    public static Run build(ScriptType type, String script) {
        return switch (type) {
            case BASH -> new Run(script, null);
            case POWERSHELL -> new Run(WINDOWS_COMMAND, powershellWrapper(script));
            case CMD -> new Run(WINDOWS_COMMAND, cmdWrapper(script));
        };
    }

    public static String cleanOutput(ScriptType type, String output) {
        if (type == ScriptType.BASH) {
            return output;
        }
        String normalized = output.startsWith("\uFEFF") ? output.substring(1) : output;
        return normalized.replace("\r\n", "\n");
    }

    static String powershellWrapper(String script) {
        return windowsRun(POWERSHELL_TEMPLATE, script).stdin();
    }

    static String cmdWrapper(String script) {
        return windowsRun(CMD_TEMPLATE, script).stdin();
    }

    /** Template lines joined with one space, {SCRIPT} = base64(UTF-8(script)), plus "\n". */
    static Run windowsRun(String template, String script) {
        String oneLine = String.join(" ", template.strip().split("\n"));
        String b64 = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_8));
        return new Run(WINDOWS_COMMAND, oneLine.replace("{SCRIPT}", b64) + "\n");
    }
}
