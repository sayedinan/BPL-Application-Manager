package com.bpl.orderapp.admin.application;

import java.util.Map;

/**
 * The optional texts a Sys.Admin can set for one application's emails and SMS messages. A missing text is
 * {@code null}, which means the standard wording is used.
 */
record CustomMessages(
        String emailStart,
        String emailStop,
        String emailExternalOnline,
        String emailExternalOffline,
        String smsStart,
        String smsStop,
        String smsExternalOnline,
        String smsExternalOffline) {

    /** Call {@link ApplicationInput#requireTextFields} first: every value must be text. */
    static CustomMessages from(Map<String, Object> req) {
        return new CustomMessages(
                (String) req.get("emailStartMessage"),
                (String) req.get("emailStopMessage"),
                (String) req.get("emailExternalOnlineMessage"),
                (String) req.get("emailExternalOfflineMessage"),
                (String) req.get("smsStartMessage"),
                (String) req.get("smsStopMessage"),
                (String) req.get("smsExternalOnlineMessage"),
                (String) req.get("smsExternalOfflineMessage"));
    }

    /** SMS texts are checked first. */
    void requireShortEnough() {
        ApplicationInput.rejectIfAnySmsTooLong(smsStart, smsStop, smsExternalOnline, smsExternalOffline);
        ApplicationInput.rejectIfAnyEmailTooLong(emailStart, emailStop, emailExternalOnline, emailExternalOffline);
    }

    void applyTo(Application app) {
        app.setEmailStartMessage(emailStart);
        app.setEmailStopMessage(emailStop);
        app.setEmailExternalOnlineMessage(emailExternalOnline);
        app.setEmailExternalOfflineMessage(emailExternalOffline);
        app.setSmsStartMessage(smsStart);
        app.setSmsStopMessage(smsStop);
        app.setSmsExternalOnlineMessage(smsExternalOnline);
        app.setSmsExternalOfflineMessage(smsExternalOffline);
    }
}
