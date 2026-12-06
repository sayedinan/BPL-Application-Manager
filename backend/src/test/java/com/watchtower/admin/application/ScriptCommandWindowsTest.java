package com.watchtower.admin.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

@EnabledOnOs(OS.WINDOWS)
class ScriptCommandWindowsTest {

    private static LocalWindowsShell.Result ps(String script) throws Exception {
        return LocalWindowsShell.run(ScriptCommand.build(ScriptType.POWERSHELL, script), false, Map.of());
    }

    private static LocalWindowsShell.Result cmd(String script) throws Exception {
        return LocalWindowsShell.run(ScriptCommand.build(ScriptType.CMD, script), false, Map.of());
    }

    private static void assertPs(String script, int exit, String out) throws Exception {
        LocalWindowsShell.Result r = ps(script);
        assertThat(r.exit()).as(script).isEqualTo(exit);
        if (out != null) {
            assertThat(r.stdout()).as(script).isEqualTo(out);
        }
    }

    @Test
    void powershellExitCodes() throws Exception {
        assertPs("exit 7", 7, null);
        assertPs("Write-Output hi", 0, "hi\n");
        assertPs("throw 'x'", 1, null);
        assertPs("cmd /c exit 5", 5, null);
        assertPs("cmd /c exit 4; Write-Output ok", 4, null);
        assertPs("cmd /c exit 5; exit 0", 0, null);
    }

    @Test
    void powershellStopsAtTheFirstError() throws Exception {
        LocalWindowsShell.Result r = ps("Get-Item 'C:\\wt-does-not-exist'; Write-Output after");
        assertThat(r.exit()).isEqualTo(1);
        assertThat(r.stdout()).doesNotContain("after");
    }

    @Test
    void powershellOutputIsUtf8() throws Exception {
        assertPs(
                "Write-Output 'Gr\u00fc\u00dfe \u2713 \u011f\u00fc\u015f'",
                0,
                "Gr\u00fc\u00dfe \u2713 \u011f\u00fc\u015f\n");
    }

    @Test
    void aNativeProgramWritingToStderrKeepsItsExitCode() throws Exception {
        assertPs("cmd /c \"echo warn 1>&2\"", 0, null);
        assertPs("cmd /c \"echo warn 1>&2 & exit 3\"", 3, null);
    }

    @Test
    void cmdRunsMultiLineScripts() throws Exception {
        LocalWindowsShell.Result r = cmd("echo one\necho two\r\nexit /b 3");
        assertThat(r.stdout()).isEqualTo("one\ntwo\n");
        assertThat(r.exit()).isEqualTo(3);
    }

    @Test
    void cmdOutputIsUtf8() throws Exception {
        assertThat(cmd("echo Gr\u00fc\u00dfe \u2713").stdout()).isEqualTo("Gr\u00fc\u00dfe \u2713\n");
    }

    @Test
    void cmdTempFileIsDeletedEvenWhenTheScriptFails(@TempDir Path tmp) throws Exception {
        Path dir = Files.createDirectory(tmp.resolve("with space"));
        LocalWindowsShell.Result r = LocalWindowsShell.run(
                ScriptCommand.build(ScriptType.CMD, "echo %~f0& exit /b 2"),
                false,
                Map.of("TMP", dir.toString(), "TEMP", dir.toString()));
        assertThat(r.exit()).isEqualTo(2);
        assertThat(r.stdout().trim().toLowerCase()).startsWith(dir.toString().toLowerCase());
        try (Stream<Path> files = Files.list(dir)) {
            assertThat(files.map(p -> p.getFileName().toString()))
                    .noneMatch(n -> n.startsWith("watchtower-") && n.endsWith(".cmd"));
        }
    }

    @Test
    void worksUnderEitherDefaultShell() throws Exception {
        for (boolean psShell : new boolean[] {false, true}) {
            LocalWindowsShell.Result ok = LocalWindowsShell.run(
                    ScriptCommand.build(ScriptType.POWERSHELL, "Write-Output hi"), psShell, Map.of());
            assertThat(ok.stdout()).as("psShell=" + psShell).isEqualTo("hi\n");
            assertThat(ok.exit()).isZero();
            LocalWindowsShell.Result bad =
                    LocalWindowsShell.run(ScriptCommand.build(ScriptType.POWERSHELL, "exit 7"), psShell, Map.of());
            assertThat(bad.exit()).as("psShell=" + psShell).isNotZero();
        }
    }

    @Test
    void doesNotWaitForInput() {
        for (boolean psShell : new boolean[] {false, true}) {
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
                LocalWindowsShell.Result r = LocalWindowsShell.run(
                        ScriptCommand.build(
                                ScriptType.POWERSHELL, "$null = [Console]::In.ReadToEnd(); Write-Output hi"),
                        psShell,
                        Map.of());
                assertThat(r.stdout()).isEqualTo("hi\n");
            });
        }
    }

    @Test
    void noLengthIsBlocked() throws Exception {
        for (int pad = 0; pad < 12; pad++) {
            LocalWindowsShell.Result p = ps("Write-Output 'x'\n#" + "a".repeat(pad));
            assertThat(p.exit()).as("ps pad " + pad).isZero();
            assertThat(p.stdout()).as("ps pad " + pad).isEqualTo("x\n");
            LocalWindowsShell.Result c = cmd("echo x\nrem " + "a".repeat(pad));
            assertThat(c.exit()).as("cmd pad " + pad).isZero();
            assertThat(c.stdout()).as("cmd pad " + pad).isEqualTo("x\n");
        }
    }

    @Test
    void aLargeScriptRuns() throws Exception {
        LocalWindowsShell.Result p = ps("Write-Output 'x'" + "\n# aaaaaaaaaa".repeat(20_000));
        assertThat(p.exit()).isZero();
        assertThat(p.stdout()).isEqualTo("x\n");
        LocalWindowsShell.Result c = cmd("echo x" + "\nrem aaaaaaaaaa".repeat(20_000));
        assertThat(c.exit()).isZero();
        assertThat(c.stdout()).isEqualTo("x\n");
    }
}
