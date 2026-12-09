package com.watchtower.admin.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class CmdScriptCheckTest {

    private static final String BASE = "cmd scripts get only basic checks: saved.";

    @Test
    void balancedParenthesesGiveNoFinding() {
        assertThat(CmdScriptCheck.findings("start", "if exist x (\n  echo \"(\"\n)"))
                .isEmpty();
    }

    @Test
    void aClosingParenthesisWithoutAnOpeningOneIsReported() {
        assertThat(CmdScriptCheck.findings("stop", "echo a\necho b)"))
                .containsExactly("stop script line 2: \")\" has no matching \"(\"");
    }

    @Test
    void anUnclosedParenthesisIsReportedAtItsLine() {
        assertThat(CmdScriptCheck.findings("log", "echo a\nif x (\n  echo b"))
                .containsExactly("log script line 2: \"(\" is never closed");
    }

    @Test
    void escapedParenthesesAndRemarksAreIgnored() {
        String script = "echo ^(x\nrem (\nREM(\n:: (\n@rem (\n  @Rem (";
        assertThat(CmdScriptCheck.findings("start", script)).isEmpty();
    }

    @Test
    void percentZeroIsReported() {
        assertThat(CmdScriptCheck.findings("start", "cd /d %~dp0\necho %0 %~f0\necho %10"))
                .containsExactly(
                        "start script line 1: %~dp0 and %0 point to a temporary copy of the script, not to its usual"
                                + " folder",
                        "start script line 2: %~dp0 and %0 point to a temporary copy of the script, not to its usual"
                                + " folder");
    }

    @Test
    void pauseIsReported() {
        String msg =
                "\"pause\" is not needed: it does not wait here and only adds \"Press any key to continue\" to the output";
        assertThat(CmdScriptCheck.findings("start", "pause\n@PAUSE\necho x & pause\necho pause"))
                .containsExactly(
                        "start script line 1: " + msg, "start script line 2: " + msg, "start script line 3: " + msg);
    }

    @Test
    void warningTextIsExact() {
        assertThat(CmdScriptCheck.warning("echo a", "echo b", "echo c")).isEqualTo(BASE);

        String pauses = "pause\npause\npause\npause\npause\npause\npause";
        String w = CmdScriptCheck.warning(pauses, "echo b", "echo c");
        String msg =
                "\"pause\" is not needed: it does not wait here and only adds \"Press any key to continue\" to the output";
        assertThat(w)
                .isEqualTo(BASE + " Possible problems: "
                        + String.join(
                                "; ",
                                List.of(
                                        "start script line 1: " + msg,
                                        "start script line 2: " + msg,
                                        "start script line 3: " + msg,
                                        "start script line 4: " + msg,
                                        "start script line 5: " + msg))
                        + "; and 2 more.");
    }
}
