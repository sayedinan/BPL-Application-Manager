package com.watchtower.admin.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.jcraft.jsch.Session;
import com.watchtower.admin.ssh.SshConnection;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PowerShellSyntaxCheckTest {

    private final SshConnection ssh = mock(SshConnection.class);
    private final Session session = mock(Session.class);
    private final PowerShellSyntaxCheck check = new PowerShellSyntaxCheck(ssh);
    private final ServerLogin login = new ServerLogin("192.0.2.1", 22, "ops", "pw", "SHA256:abc");

    private static SshConnection.SshResult ok(String stdout) {
        return new SshConnection.SshResult(stdout, 0);
    }

    @Test
    void readsFindingsBetweenTheMarkers() {
        String out = "﻿noise\r\nWATCHTOWER-PARSE-BEGIN\r\nERROR 2 Missing closing '}'.\r\nignored line\r\n"
                + "ERROR 7 Unexpected token.\r\nWATCHTOWER-PARSE-END\r\n";

        List<Map<String, String>> findings = PowerShellSyntaxCheck.readFindings("start", ok(out));

        assertThat(findings)
                .containsExactly(
                        Map.of("script", "start", "line", "2", "message", "Missing closing '}'."),
                        Map.of("script", "start", "line", "7", "message", "Unexpected token."));
    }

    @Test
    void noMarkersMeansNotChecked() {
        assertThat(PowerShellSyntaxCheck.readFindings(
                        "start", new SshConnection.SshResult("powershell: command not found", 127)))
                .isNull();
        assertThat(PowerShellSyntaxCheck.readFindings(
                        "start", new SshConnection.SshResult("WATCHTOWER-PARSE-BEGIN\nWATCHTOWER-PARSE-END\n", 1)))
                .isNull();
        assertThat(PowerShellSyntaxCheck.readFindings("start", ok("WATCHTOWER-PARSE-END\nWATCHTOWER-PARSE-BEGIN\n")))
                .isNull();
    }

    @Test
    void withoutAFingerprintNothingIsSent() throws Exception {
        for (ServerLogin bad :
                List.of(new ServerLogin("h", 22, "u", "pw", " "), new ServerLogin("h", 22, "u", null, "SHA256:x"))) {
            PowerShellSyntaxCheck.Result result = check.check(bad, "a", "b", "c");
            assertThat(result.allChecked()).isFalse();
            assertThat(result.findings()).isEmpty();
        }
        verify(ssh, never()).openUncached(any(), anyInt(), any(), any(), any());
    }

    @Test
    void anUnreachableServerMeansNotChecked() throws Exception {
        when(ssh.openUncached(any(), anyInt(), any(), any(), any())).thenThrow(new java.io.IOException("down"));

        assertThat(check.check(login, "a", "b", "c").allChecked()).isFalse();
    }

    @Test
    void aTimeoutSkipsTheRest() throws Exception {
        when(ssh.openUncached(any(), anyInt(), any(), any(), any())).thenReturn(session);
        when(ssh.runScriptWithTimeout(any(), anyString(), anyString(), anyInt()))
                .thenReturn(new SshConnection.SshResult("", -1));

        PowerShellSyntaxCheck.Result result = check.check(login, "a", "b", "c");

        assertThat(result.allChecked()).isFalse();
        verify(ssh, times(1)).runScriptWithTimeout(eq(session), anyString(), anyString(), eq(20_000));
        verify(session).disconnect();
    }

    @Test
    void findingsFromEveryScriptAreCollectedInOrder() throws Exception {
        when(ssh.openUncached(any(), anyInt(), any(), any(), any())).thenReturn(session);
        when(ssh.runScriptWithTimeout(any(), anyString(), anyString(), anyInt()))
                .thenReturn(ok("WATCHTOWER-PARSE-BEGIN\nERROR 1 bad\nWATCHTOWER-PARSE-END\n"))
                .thenReturn(ok("WATCHTOWER-PARSE-BEGIN\nWATCHTOWER-PARSE-END\n"))
                .thenReturn(ok("WATCHTOWER-PARSE-BEGIN\nERROR 3 worse\nWATCHTOWER-PARSE-END\n"));

        PowerShellSyntaxCheck.Result result = check.check(login, "a", "b", "c");

        verify(ssh).openUncached("192.0.2.1", 22, "ops", "pw", "SHA256:abc");
        assertThat(result.allChecked()).isTrue();
        assertThat(result.findings())
                .containsExactly(
                        Map.of("script", "start", "line", "1", "message", "bad"),
                        Map.of("script", "log", "line", "3", "message", "worse"));
    }

    @Test
    void theCheckCommandLineIsFixed() {
        for (String s : List.of("a", "x".repeat(10_000), "ğ".repeat(600))) {
            ScriptCommand.Run run = PowerShellSyntaxCheck.command(s);

            assertThat(run.command()).isEqualTo(ScriptCommand.WINDOWS_COMMAND);
            ScriptCommandTest.assertSafeCommandLine(run.command());
            assertThat(run.stdin()).matches("^[\\x20-\\x7E]+\\n$");
            String stdin = run.stdin();
            int from = stdin.indexOf("FromBase64String('") + "FromBase64String('".length();
            String b64 = stdin.substring(from, stdin.indexOf("')", from));
            assertThat(new String(Base64.getDecoder().decode(b64), StandardCharsets.UTF_8))
                    .isEqualTo(s);
        }
    }
}
