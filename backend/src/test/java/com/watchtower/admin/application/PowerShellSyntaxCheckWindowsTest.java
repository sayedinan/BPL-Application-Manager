package com.watchtower.admin.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.watchtower.admin.ssh.SshConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

@EnabledOnOs(OS.WINDOWS)
class PowerShellSyntaxCheckWindowsTest {

    private static List<Map<String, String>> parse(String script, boolean psDefault) throws Exception {
        LocalWindowsShell.Result r = LocalWindowsShell.run(PowerShellSyntaxCheck.command(script), psDefault, Map.of());
        List<Map<String, String>> findings =
                PowerShellSyntaxCheck.readFindings("start", new SshConnection.SshResult(r.stdout(), r.exit()));
        assertThat(findings).as(r.stdout()).isNotNull();
        return findings;
    }

    @Test
    void aRealParseErrorHasItsLine() throws Exception {
        List<Map<String, String>> findings = parse("Write-Output ok\nif ($x) {", false);

        assertThat(findings).hasSize(1);
        assertThat(findings.get(0)).containsEntry("script", "start").containsEntry("line", "2");
        assertThat(findings.get(0).get("message")).isNotBlank();
    }

    @Test
    void validScriptsHaveNoFindings() throws Exception {
        assertThat(parse("$x = Get-Service\nif ($x) { Write-Output 'ğ' }", false))
                .isEmpty();
    }

    @Test
    void theCheckNeverRunsTheScript(@TempDir Path dir) throws Exception {
        Path marker = dir.resolve("ran.txt");

        assertThat(parse("New-Item -ItemType File -Path '" + marker + "'", false))
                .isEmpty();
        assertThat(marker).doesNotExist();
        assertThat(Files.exists(marker)).isFalse();
    }

    @Test
    void worksUnderThePowerShellDefaultShell() throws Exception {
        List<Map<String, String>> findings = parse("Write-Output ok\nif ($x) {", true);

        assertThat(findings).hasSize(1);
        assertThat(findings.get(0)).containsEntry("line", "2");
    }
}
