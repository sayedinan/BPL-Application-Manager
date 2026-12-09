package com.watchtower.admin.application;

import com.jcraft.jsch.Session;
import com.watchtower.admin.ssh.SshConnection;
import java.util.Locale;

/** Finds out whether a server runs Linux or Windows. It never throws: any problem means UNKNOWN. */
final class ServerOsProbe {

    static final int PROBE_TIMEOUT_MS = 10_000;

    private ServerOsProbe() {}

    static ServerOs detect(SshConnection ssh, Session session) {
        try {
            ServerOs fromUname = fromUname(ssh.runScriptWithTimeout(session, "uname -s", PROBE_TIMEOUT_MS));
            if (fromUname != null) {
                return fromUname;
            }
        } catch (Exception e) {
            // fall through to the Windows check
        }
        try {
            if (isWindowsVer(ssh.runScriptWithTimeout(session, "cmd /c ver", PROBE_TIMEOUT_MS))) {
                return ServerOs.WINDOWS;
            }
        } catch (Exception e) {
            // UNKNOWN
        }
        return ServerOs.UNKNOWN;
    }

    /** LINUX or WINDOWS from the `uname -s` answer, or null when there is no usable answer. */
    static ServerOs fromUname(SshConnection.SshResult result) {
        if (result == null || result.exitCode != 0 || result.stdout == null) {
            return null;
        }
        String first = result.stdout.strip().lines().findFirst().orElse("").strip();
        if (first.isEmpty()) {
            return null;
        }
        String upper = first.toUpperCase(Locale.ROOT);
        boolean windows = upper.startsWith("MINGW") || upper.startsWith("MSYS") || upper.startsWith("CYGWIN");
        return windows ? ServerOs.WINDOWS : ServerOs.LINUX;
    }

    static boolean isWindowsVer(SshConnection.SshResult result) {
        return result != null
                && result.exitCode == 0
                && result.stdout != null
                && result.stdout.toLowerCase(Locale.ROOT).contains("windows");
    }
}
