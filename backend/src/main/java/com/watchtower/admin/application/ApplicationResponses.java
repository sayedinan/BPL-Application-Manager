package com.watchtower.admin.application;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.watchtower.admin.log.ApplicationLogLine;
import java.util.List;
import java.util.Map;

/** The JSON bodies of the application endpoints. Field order is the JSON key order. */
final class ApplicationResponses {

    private ApplicationResponses() {}

    /** One row of the application list. {@code startedAt} is ISO-8601 UTC, and null unless online. */
    record Summary(Long id, String name, String groupName, boolean online, String startedAt) {

        static Summary of(ApplicationListRow row) {
            boolean online = Boolean.TRUE.equals(row.online());
            String startedAt = online && row.streakStartedAt() != null
                    ? row.streakStartedAt().toString()
                    : null;
            return new Summary(row.id(), row.name(), row.groupName(), online, startedAt);
        }
    }

    record Details(
            Long id,
            String name,
            String serverIp,
            int sshPort,
            String scriptType,
            String sshUsername,
            String sshHostKeyFingerprint,
            String startScript,
            String emailStartMessage,
            String emailStopMessage,
            String emailExternalOnlineMessage,
            String emailExternalOfflineMessage,
            String smsStartMessage,
            String smsStopMessage,
            String smsExternalOnlineMessage,
            String smsExternalOfflineMessage,
            String stopScript,
            String logScript,
            boolean online) {

        static Details of(Application app, boolean online) {
            return new Details(
                    app.getId(),
                    app.getName(),
                    // getHostAddress(), not toString(): InetAddress.toString() adds a leading "/".
                    app.getServerIp().getHostAddress(),
                    app.getSshPort(),
                    app.getScriptType().name(),
                    app.getSshUsername(),
                    app.getSshHostKeyFingerprint(),
                    app.getStartScript(),
                    app.getEmailStartMessage(),
                    app.getEmailStopMessage(),
                    app.getEmailExternalOnlineMessage(),
                    app.getEmailExternalOfflineMessage(),
                    app.getSmsStartMessage(),
                    app.getSmsStopMessage(),
                    app.getSmsExternalOnlineMessage(),
                    app.getSmsExternalOfflineMessage(),
                    app.getStopScript(),
                    app.getLogScript(),
                    online);
        }
    }

    /** Snake-case keys: the frontend's AppLogs reads them. {@code captured_at} is ISO-8601 UTC. */
    record LogLine(
            @JsonProperty("line_number") long lineNumber,
            String content,
            @JsonProperty("captured_at") String capturedAt) {

        static LogLine of(ApplicationLogLine line) {
            return new LogLine(
                    line.getLineNumber(),
                    line.getContent(),
                    line.getCapturedAt().toString());
        }
    }

    /**
     * {@code CONFIRM_HOST_KEY} carries only the fingerprint to confirm; {@code OK} also carries the
     * detected server OS.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record ConnectionTest(String status, String serverOs, String fingerprint) {

        static ConnectionTest confirmHostKey(String fingerprint) {
            return new ConnectionTest("CONFIRM_HOST_KEY", null, fingerprint);
        }

        static ConnectionTest ok(ServerOs os, String fingerprint) {
            return new ConnectionTest("OK", os.name(), fingerprint);
        }
    }

    /** Time spent online and offline. Timestamps are ISO-8601 UTC, and null when it never happened. */
    record Stats(
            String createdAt,
            long totalUptimeSeconds,
            long totalDowntimeSeconds,
            boolean currentlyOnline,
            String currentStreakStartedAt,
            String lastRanAt,
            String lastWentOnlineAt,
            String lastWentOfflineAt,
            List<Transition> recentTransitions) {}

    /** One change of state, newest first in {@link Stats#recentTransitions()}. */
    record Transition(boolean online, String at) {}

    /** The body of a successful save: a warning to show, such as scripts saved without checking. */
    record Saved(String warning) {}

    /** Outcome of checking the scripts without saving. */
    record ScriptCheck(List<Map<String, String>> findings, String warning) {}
}
