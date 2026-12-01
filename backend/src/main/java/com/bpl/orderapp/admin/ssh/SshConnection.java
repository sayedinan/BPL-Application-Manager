package com.bpl.orderapp.admin.ssh;

import com.jcraft.jsch.*;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * SSH sign-in and running scripts on the servers of applications.
 *
 * <p><strong>The host key rule:</strong> every sign-in needs an expected fingerprint, and the server's
 * key is compared with it <em>before</em> the password is sent. A server that is not the expected one
 * never sees the password. The expected fingerprint is the saved one, except while an application is
 * being set up: then it is the one the person confirmed in Test Connection. Reading a server's key (the
 * first step of that test) sends no password at all.
 *
 * <p>Connections are kept and reused, one for each server, user, fingerprint and "purpose". Log reading
 * has its own purpose, so dropping a broken log connection cannot cut off a start or stop script.
 * What a script writes to standard error is discarded, because it can contain secrets.
 */
@Component
public class SshConnection {
    /** Open connections. The key is host, user, fingerprint and purpose. */
    private final Map<String, Session> sessionCache = new ConcurrentHashMap<>();

    private final Map<String, Object> locks = new ConcurrentHashMap<>();

    /** Log polling has its own session, so dropping it cannot cut off a start or stop script. */
    public static final String LOG_PURPOSE = "log";

    private static final int MAX_OUTPUT_CHARS = 1_000_000;

    private static final int SSH_PORT = 22;

    private final int port;

    /** The constructor the application uses. */
    public SshConnection() {
        this(SSH_PORT);
    }

    /** For tests, which run their own server on a free port. */
    SshConnection(int port) {
        this.port = port;
    }

    @jakarta.annotation.PreDestroy
    public void shutdown() {
        sessionCache.values().forEach(Session::disconnect);
        sessionCache.clear();
    }

    private String cacheKey(String host, String user, String fingerprint, String purpose) {
        return host + ":" + user + ":" + (fingerprint == null ? "" : fingerprint) + ":" + purpose;
    }

    public Session connect(String host, String user, String pass, String fingerprint) throws Exception {
        return connect(host, user, pass, fingerprint, "default");
    }

    public Session connect(String host, String user, String pass, String fingerprint, String purpose) throws Exception {
        // Without a pinned host key, whoever answers on this address would get the saved password.
        if (fingerprint == null || fingerprint.isBlank()) {
            throw new SecurityException("SSH_AUTH_FAILED: no host key fingerprint saved for this server; "
                    + "run Test Connection on the application and save it");
        }
        String key = cacheKey(host, user, fingerprint, purpose);
        Session session = sessionCache.get(key);
        if (session != null && session.isConnected()) {
            return session;
        }
        // Serialize per cache key so concurrent callers don't each open a
        // session and leak the loser.
        synchronized (locks.computeIfAbsent(key, k -> new Object())) {
            session = sessionCache.get(key);
            if (session != null && session.isConnected()) {
                return session;
            }
            Session fresh = openSession(host, user, pass, fingerprint);
            sessionCache.put(key, fresh);
            return fresh;
        }
    }

    /**
     * Opens a one-off, uncached session (e.g. for test-connection, where the
     * supplied credentials must really be exercised). Caller must disconnect.
     */
    public Session openUncached(String host, String user, String pass, String fingerprint) throws Exception {
        return openSession(host, user, pass, fingerprint);
    }

    /**
     * Reads the server's host key fingerprint without signing in. No password is
     * given, and the handshake is refused as soon as the key has been seen.
     */
    public String readHostKeyFingerprint(String host, String user) throws Exception {
        JSch jsch = new JSch();
        FingerprintRepository seen = new FingerprintRepository(jsch, null);
        jsch.setHostKeyRepository(seen);
        Session s = jsch.getSession(user, host, port);
        s.setConfig("StrictHostKeyChecking", "yes");
        try {
            s.connect(10000);
        } catch (JSchException e) {
            if (seen.presented == null) {
                throw e; // failed before the server showed its key
            }
        } finally {
            s.disconnect();
        }
        return seen.presented;
    }

    private Session openSession(String host, String user, String pass, String fingerprint) throws Exception {
        if (fingerprint == null || fingerprint.isBlank()) {
            throw new SecurityException("SSH_AUTH_FAILED: a host key fingerprint is required");
        }
        JSch jsch = new JSch();
        // Verify the host key DURING key exchange, i.e. before the password is sent.
        // StrictHostKeyChecking=yes plus a repository that only accepts the expected
        // fingerprint makes JSch abort otherwise.
        jsch.setHostKeyRepository(new FingerprintRepository(jsch, fingerprint.trim()));
        Session s = jsch.getSession(user, host, port);
        s.setPassword(pass);
        s.setConfig("StrictHostKeyChecking", "yes");
        try {
            s.connect(10000);
        } catch (JSchException e) {
            String m = String.valueOf(e.getMessage());
            if ((m.contains("HostKey") || m.contains("reject"))) {
                throw new SecurityException("SSH_AUTH_FAILED: host key fingerprint mismatch");
            }
            throw e;
        }
        return s;
    }

    private static final class FingerprintRepository implements HostKeyRepository {
        private final JSch jsch;
        private final String expected; // null: accept nothing, only record
        private volatile String presented;

        FingerprintRepository(JSch jsch, String expected) {
            this.jsch = jsch;
            this.expected = expected;
        }

        @Override
        public int check(String host, byte[] key) {
            try {
                HostKey hk = new HostKey(host, key);
                presented = hk.getFingerPrint(jsch);
                return expected != null && expected.equalsIgnoreCase(presented) ? OK : NOT_INCLUDED;
            } catch (JSchException e) {
                return NOT_INCLUDED;
            }
        }

        @Override
        public void add(HostKey hostkey, UserInfo ui) {}

        @Override
        public void remove(String host, String type) {}

        @Override
        public void remove(String host, String type, byte[] key) {}

        @Override
        public String getKnownHostsRepositoryID() {
            return "fingerprint-pin";
        }

        @Override
        public HostKey[] getHostKey() {
            return new HostKey[0];
        }

        @Override
        public HostKey[] getHostKey(String host, String type) {
            return new HostKey[0];
        }
    }

    /** Drops a connection that failed, so that the next call opens a new one. */
    public void invalidateCache(String host, String user, String fingerprint, String purpose) {
        String key = cacheKey(host, user, fingerprint, purpose);
        Session session = sessionCache.get(key);
        if (session != null) {
            session.disconnect();
        }
        sessionCache.remove(key);
    }

    /**
     * Closes a kept connection, for example when its application is deleted. Each purpose has its own
     * connection, so close each one.
     */
    public void closeConnection(String host, String user, String fingerprint) {
        closeConnection(host, user, fingerprint, "default");
    }

    public void closeConnection(String host, String user, String fingerprint, String purpose) {
        String key = cacheKey(host, user, fingerprint, purpose);
        Session session = sessionCache.remove(key);
        if (session != null) {
            session.disconnect();
        }
    }

    /** The two-minute limit. The application passes its own limit; tests use this one. */
    public SshResult runScript(Session session, String script) throws Exception {
        return runScriptWithTimeout(session, script, 120_000);
    }

    /**
     * Runs a script. On timeout the channel is closed and exitCode is -1
     * (never 0), so callers cannot mistake a hung script for success.
     * Output is drained after the channel closes and capped.
     */
    public SshResult runScriptWithTimeout(Session session, String script, int timeoutMs) throws Exception {
        ChannelExec ch = (ChannelExec) session.openChannel("exec");
        try {
            ch.setCommand(script);
            ch.setInputStream(null);
            // Remote error output is dropped (JSch default). It can hold secrets, and
            // JSch closes a stream it is given, which would close the backend's own.
            java.io.InputStream in = ch.getInputStream();
            ch.connect();
            byte[] tmp = new byte[1024];
            StringBuilder out = new StringBuilder();
            long start = System.currentTimeMillis();
            boolean timedOut = false;
            while (true) {
                drain(in, tmp, out);
                if (ch.isClosed()) {
                    drain(in, tmp, out); // trailing output after close
                    break;
                }
                if (System.currentTimeMillis() - start >= timeoutMs) {
                    timedOut = true;
                    break;
                }
                Thread.sleep(100);
            }
            int exit = timedOut ? -1 : (ch.getExitStatus() >= 0 ? ch.getExitStatus() : -1);
            return new SshResult(out.toString(), exit);
        } finally {
            ch.disconnect();
        }
    }

    private static void drain(java.io.InputStream in, byte[] tmp, StringBuilder out) throws java.io.IOException {
        while (in.available() > 0) {
            int i = in.read(tmp, 0, tmp.length);
            if (i < 0) break;
            if (out.length() < MAX_OUTPUT_CHARS) {
                out.append(new String(tmp, 0, i, java.nio.charset.StandardCharsets.UTF_8));
            }
        }
    }

    public static class SshResult {
        public final String stdout;
        public final int exitCode;

        public SshResult(String stdout, int exitCode) {
            this.stdout = stdout;
            this.exitCode = exitCode;
        }
    }
}
