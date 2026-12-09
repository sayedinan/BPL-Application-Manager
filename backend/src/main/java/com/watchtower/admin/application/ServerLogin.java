package com.watchtower.admin.application;

/** Where and how to sign in for a one-off check. The password never appears in {@link #toString()}. */
record ServerLogin(String host, int port, String user, String password, String fingerprint) {

    @Override
    public String toString() {
        return "ServerLogin[" + host + ":" + port + " " + user + "]";
    }
}
