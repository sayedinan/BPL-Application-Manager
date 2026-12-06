package com.watchtower.admin.application;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Test helper that runs a command the way Windows OpenSSH does: through the account's default
 * shell (cmd.exe or powershell.exe). Standard error is discarded. Stdin is written and closed when
 * the run has input; otherwise it stays open, as with JSch.
 */
final class LocalWindowsShell {

    record Result(String stdout, int exit) {}

    private static final long LIMIT_SECONDS = 60;

    private LocalWindowsShell() {}

    static Result run(ScriptCommand.Run run, boolean powershellDefaultShell, Map<String, String> extraEnv)
            throws IOException, InterruptedException {
        ProcessBuilder pb = powershellDefaultShell
                ? new ProcessBuilder("powershell.exe", "-NoProfile", "-c", run.command())
                : new ProcessBuilder("cmd.exe", "/c", run.command());
        pb.environment().putAll(extraEnv);
        pb.redirectError(ProcessBuilder.Redirect.DISCARD);
        Process process = pb.start();
        if (run.stdin() != null) {
            Thread writer = new Thread(() -> {
                try (OutputStream in = process.getOutputStream()) {
                    in.write(run.stdin().getBytes(StandardCharsets.UTF_8));
                } catch (IOException ignored) {
                    // process ended early: its exit code tells the story
                }
            });
            writer.setDaemon(true);
            writer.start();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream in = process.getInputStream()) {
                in.transferTo(out);
            } catch (IOException ignored) {
                // process killed: keep what we have
            }
        });
        reader.setDaemon(true);
        reader.start();
        if (!process.waitFor(LIMIT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            process.waitFor();
            reader.join(5_000);
            return new Result(decode(out), -1);
        }
        reader.join(5_000);
        return new Result(decode(out), process.exitValue());
    }

    private static String decode(ByteArrayOutputStream out) {
        return ScriptCommand.cleanOutput(ScriptType.POWERSHELL, new String(out.toByteArray(), StandardCharsets.UTF_8));
    }
}
