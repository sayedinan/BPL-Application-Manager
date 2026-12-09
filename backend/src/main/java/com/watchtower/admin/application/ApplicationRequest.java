package com.watchtower.admin.application;

import java.util.Map;

/**
 * What the browser sends to create or edit an application, or to test a connection. Values are as sent:
 * the checks, and the order in which they run, are in {@link ApplicationService}.
 */
record ApplicationRequest(
        String name,
        String serverIp,
        String sshPort,
        String scriptType,
        String sshUsername,
        String sshPassword,
        String sshHostKeyFingerprint,
        String startScript,
        String stopScript,
        String logScript,
        CustomMessages messages) {

    /**
     * Read from the raw JSON body rather than bound by Jackson, which would turn {@code 5} into
     * {@code "5"}: a field that is not text is refused with "&lt;field&gt; must be text".
     */
    static ApplicationRequest from(Map<String, Object> body) {
        for (Map.Entry<String, Object> field : body.entrySet()) {
            if (field.getValue() != null && !(field.getValue() instanceof String)) {
                throw ApplicationInput.invalid(field.getKey() + " must be text");
            }
        }
        return new ApplicationRequest(
                text(body, "name"),
                text(body, "serverIp"),
                text(body, "sshPort"),
                text(body, "scriptType"),
                text(body, "sshUsername"),
                text(body, "sshPassword"),
                text(body, "sshHostKeyFingerprint"),
                text(body, "startScript"),
                text(body, "stopScript"),
                text(body, "logScript"),
                new CustomMessages(
                        text(body, "emailStartMessage"),
                        text(body, "emailStopMessage"),
                        text(body, "emailExternalOnlineMessage"),
                        text(body, "emailExternalOfflineMessage"),
                        text(body, "smsStartMessage"),
                        text(body, "smsStopMessage"),
                        text(body, "smsExternalOnlineMessage"),
                        text(body, "smsExternalOfflineMessage")));
    }

    private static String text(Map<String, Object> body, String key) {
        return (String) body.get(key);
    }
}
