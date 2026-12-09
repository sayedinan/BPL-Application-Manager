package com.watchtower.admin.application;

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
