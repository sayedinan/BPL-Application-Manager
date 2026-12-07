package com.watchtower.admin.application;

import com.jcraft.jsch.Session;
import com.watchtower.admin.ssh.SshConnection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Parses PowerShell scripts on the target server and never runs them. Nothing about the scripts,
 * their findings or the password is logged.
 */
@Component
public class PowerShellSyntaxCheck {

    static final int CHECK_TIMEOUT_MS = 20_000;

    private static final Logger log = LoggerFactory.getLogger(PowerShellSyntaxCheck.class);

    private static final String PARSE_TEMPLATE = """
            try { [Console]::OutputEncoding = New-Object Text.UTF8Encoding $false } catch { };
            $s = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('{SCRIPT}'));
            $t = $null; $e = $null;
            $null = [Management.Automation.Language.Parser]::ParseInput($s, [ref]$t, [ref]$e);
            'WATCHTOWER-PARSE-BEGIN';
            foreach ($x in $e) { 'ERROR ' + $x.Extent.StartLineNumber + ' ' + ($x.Message -replace '\\s+', ' ') };
            'WATCHTOWER-PARSE-END';
            exit 0
            """;

    private static final Pattern ERROR_LINE = Pattern.compile("^ERROR (\\d+) (.*)$");

    private final SshConnection ssh;

    PowerShellSyntaxCheck(SshConnection ssh) {
        this.ssh = ssh;
    }

    /** allChecked is false when any script could not be checked. */
    record Result(List<Map<String, String>> findings, boolean allChecked) {}

    Result check(ServerLogin login, String startScript, String stopScript, String logScript) {
        List<Map<String, String>> findings = new ArrayList<>();
        // No password goes to a server whose key is not pinned.
        if (login == null
                || login.password() == null
                || login.fingerprint() == null
                || login.fingerprint().isBlank()) {
            return new Result(findings, false);
        }
        Session session = null;
        try {
            session = ssh.openUncached(login.host(), login.port(), login.user(), login.password(), login.fingerprint());
            String[] names = {"start", "stop", "log"};
            String[] scripts = {startScript, stopScript, logScript};
            for (int i = 0; i < names.length; i++) {
                ScriptCommand.Run run = command(scripts[i]);
                SshConnection.SshResult result =
                        ssh.runScriptWithTimeout(session, run.command(), run.stdin(), CHECK_TIMEOUT_MS);
                List<Map<String, String>> found = readFindings(names[i], result);
                if (found == null) {
                    return new Result(findings, false);
                }
                findings.addAll(found);
            }
            return new Result(findings, true);
        } catch (Exception e) {
            log.warn("PowerShell syntax check could not run: {}", e.getClass().getSimpleName());
            return new Result(findings, false);
        } finally {
            if (session != null) {
                try {
                    session.disconnect();
                } catch (Exception ignored) {
                    // nothing more to do
                }
            }
        }
    }

    static ScriptCommand.Run command(String script) {
        return ScriptCommand.windowsRun(PARSE_TEMPLATE, script);
    }

    /** The findings, or null when the answer is not complete. */
    static List<Map<String, String>> readFindings(String scriptName, SshConnection.SshResult result) {
        if (result == null || result.exitCode != 0 || result.stdout == null) {
            return null;
        }
        String out = ScriptCommand.cleanOutput(ScriptType.POWERSHELL, result.stdout);
        boolean begun = false;
        List<Map<String, String>> findings = new ArrayList<>();
        for (String line : out.split("\n", -1)) {
            String trimmed = line.strip();
            if (!begun) {
                begun = trimmed.equals("WATCHTOWER-PARSE-BEGIN");
            } else if (trimmed.equals("WATCHTOWER-PARSE-END")) {
                return findings;
            } else {
                Matcher m = ERROR_LINE.matcher(trimmed);
                if (m.matches()) {
                    Map<String, String> finding = new LinkedHashMap<>();
                    finding.put("script", scriptName);
                    finding.put("line", m.group(1));
                    finding.put("message", m.group(2));
                    findings.add(finding);
                }
            }
        }
        return null;
    }

    public static class SyntaxErrorException extends RuntimeException {
        private final transient List<Map<String, String>> findings;

        public SyntaxErrorException(List<Map<String, String>> findings) {
            super(describe(findings));
            this.findings = findings;
        }

        public List<Map<String, String>> getFindings() {
            return findings;
        }

        private static String describe(List<Map<String, String>> findings) {
            Map<String, String> first = findings.get(0);
            String text = "PowerShell syntax error in the " + first.get("script") + " script at line "
                    + first.get("line") + ": " + first.get("message");
            return findings.size() > 1 ? text + " (and " + (findings.size() - 1) + " more)" : text;
        }
    }
}
