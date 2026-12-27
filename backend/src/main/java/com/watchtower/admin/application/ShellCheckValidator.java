package com.watchtower.admin.application;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class ShellCheckValidator {

    /** Thrown when ShellCheck ran and reported error-severity findings. Mapped to 400 SHELLCHECK_FAILED. */
    public static class ShellCheckFailedException extends RuntimeException {
        private final transient List<Map<String, String>> findings;

        public ShellCheckFailedException(List<Map<String, String>> findings) {
            super("SHELLCHECK_FAILED: " + findings);
            this.findings = findings;
        }

        public List<Map<String, String>> getFindings() {
            return findings;
        }
    }

    /** Thrown only when ShellCheck itself could not run (not installed, timed out). Callers fail open and audit. */
    public static class ShellCheckUnavailableException extends Exception {
        public ShellCheckUnavailableException(String msg, Throwable cause) {
            super(msg, cause);
        }
    }

    public List<Map<String, String>> validate(String script) throws ShellCheckUnavailableException {
        if (script == null || script.isBlank()) return List.of();
        List<Map<String, String>> errors = new ArrayList<>();
        Process p = null;
        java.nio.file.Path input = null;
        java.nio.file.Path output = null;
        try {
            // Files instead of pipes: reading a pipe blocks until the process ends, which
            // would make the timeout below useless, and two full pipes can deadlock.
            input = java.nio.file.Files.createTempFile("shellcheck-", ".sh");
            output = java.nio.file.Files.createTempFile("shellcheck-", ".json");
            java.nio.file.Files.writeString(input, script, StandardCharsets.UTF_8);
            p = new ProcessBuilder("shellcheck", "--shell=bash", "--format=json", "-")
                    .redirectInput(input.toFile())
                    .redirectOutput(output.toFile())
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            if (!p.waitFor(15, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new ShellCheckUnavailableException("shellcheck timed out", null);
            }
            String out = java.nio.file.Files.readString(output, StandardCharsets.UTF_8);
            tools.jackson.databind.JsonNode arr = new ObjectMapper().readTree(out);
            for (tools.jackson.databind.JsonNode o : arr) {
                if ("error".equals(o.path("level").asString())) {
                    Map<String, String> d = new HashMap<>();
                    d.put("line", String.valueOf(o.path("line").asInt(0)));
                    d.put("message", o.path("message").asString(""));
                    errors.add(d);
                }
            }
        } catch (IOException | tools.jackson.core.JacksonException e) {
            // Fail-open (§12.3 v1.1) ONLY when ShellCheck is unavailable.
            throw new ShellCheckUnavailableException("shellcheck unavailable", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ShellCheckUnavailableException("shellcheck interrupted", e);
        } finally {
            if (p != null && p.isAlive()) p.destroyForcibly();
            delete(input);
            delete(output);
        }
        if (!errors.isEmpty()) throw new ShellCheckFailedException(errors);
        return errors;
    }

    private static void delete(java.nio.file.Path file) {
        if (file == null) return;
        try {
            java.nio.file.Files.deleteIfExists(file);
        } catch (IOException e) {
            file.toFile().deleteOnExit(); // still held open by a process that is being killed
        }
    }
}
