package com.watchtower.admin.ssh;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jcraft.jsch.JSchException;
import com.jcraft.jsch.Session;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.sshd.server.Environment;
import org.apache.sshd.server.ExitCallback;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.channel.ChannelSession;
import org.apache.sshd.server.command.Command;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * {@link SshConnection} against a real SSH server that this test starts on this computer only. The
 * "scripts" are names that the test server answers in a fixed way; nothing is executed.
 */
class SshConnectionTest {

    private static final String HOST = "127.0.0.1";
    private static final String USER = "ops";
    private static final String PASSWORD = "test-password";

    /** Counts how often the server was given a password. */
    private static final AtomicInteger passwordAttempts = new AtomicInteger();

    private static SshServer server;
    private static String fingerprint;

    private SshConnection ssh;

    @BeforeAll
    static void startServer() throws Exception {
        server = SshServer.setUpDefaultServer();
        server.setHost(HOST);
        server.setPort(0); // any free port
        server.setKeyPairProvider(new SimpleGeneratorHostKeyProvider());
        server.setPasswordAuthenticator((user, password, session) -> {
            passwordAttempts.incrementAndGet();
            return USER.equals(user) && PASSWORD.equals(password);
        });
        server.setCommandFactory((channel, name) -> new FakeScript(name));
        server.start();
        fingerprint = new SshConnection().readHostKeyFingerprint(HOST, server.getPort(), USER);
    }

    @AfterAll
    static void stopServer() throws IOException {
        server.stop(true);
    }

    @BeforeEach
    void newConnection() {
        ssh = new SshConnection();
        passwordAttempts.set(0);
    }

    @AfterEach
    void disconnect() {
        ssh.shutdown();
    }

    private Session connect() throws Exception {
        return ssh.connect(HOST, server.getPort(), USER, PASSWORD, fingerprint);
    }

    @Test
    void theSavedFingerprintAllowsSigningIn() throws Exception {
        assertThat(connect().isConnected()).isTrue();
        assertThat(passwordAttempts).hasValue(1);
    }

    @Test
    void aServerWithAnotherKeyNeverReceivesThePassword() {
        assertThatThrownBy(() -> ssh.connect(HOST, server.getPort(), USER, PASSWORD, "SHA256:not-this-server"))
                .isInstanceOf(SecurityException.class)
                .hasMessage("SSH_AUTH_FAILED: host key fingerprint mismatch");
        assertThatThrownBy(() -> ssh.openUncached(HOST, server.getPort(), USER, PASSWORD, "SHA256:not-this-server"))
                .isInstanceOf(SecurityException.class);
        assertThat(passwordAttempts).hasValue(0);
    }

    @Test
    void withoutASavedFingerprintNothingIsSent() {
        for (String missing : new String[] {null, "", "  "}) {
            assertThatThrownBy(() -> ssh.connect(HOST, server.getPort(), USER, PASSWORD, missing))
                    .isInstanceOf(SecurityException.class)
                    .hasMessageStartingWith("SSH_AUTH_FAILED: no host key fingerprint saved");
            assertThatThrownBy(() -> ssh.openUncached(HOST, server.getPort(), USER, PASSWORD, missing))
                    .isInstanceOf(SecurityException.class)
                    .hasMessage("SSH_AUTH_FAILED: a host key fingerprint is required");
        }
        assertThat(passwordAttempts).hasValue(0);
    }

    @Test
    void theFingerprintCanBeReadWithoutSigningIn() throws Exception {
        assertThat(ssh.readHostKeyFingerprint(HOST, server.getPort(), USER))
                .isNotBlank()
                .isEqualTo(fingerprint);
        assertThat(passwordAttempts).hasValue(0);
    }

    @Test
    void aWrongPasswordFails() {
        assertThatThrownBy(() -> ssh.connect(HOST, server.getPort(), USER, "wrong", fingerprint))
                .isInstanceOf(JSchException.class);
    }

    @Test
    void aScriptReturnsItsOutputAndExitCode() throws Exception {
        SshConnection.SshResult ok = ssh.runScript(connect(), "succeed");
        SshConnection.SshResult failed = ssh.runScript(connect(), "fail");

        assertThat(ok.stdout).isEqualTo("done\n");
        assertThat(ok.exitCode).isZero();
        assertThat(failed.exitCode).isEqualTo(3);
    }

    @Test
    void errorOutputOfTheRemoteScriptIsNotReturned() throws Exception {
        SshConnection.SshResult result = ssh.runScript(connect(), "write-errors");

        assertThat(result.stdout).isEqualTo("normal\n");
    }

    @Test
    void aScriptThatRunsTooLongReportsMinusOneAndKeepsWhatItPrinted() throws Exception {
        SshConnection.SshResult result = ssh.runScriptWithTimeout(connect(), "hang", 1_500);

        assertThat(result.exitCode).isEqualTo(-1);
        assertThat(result.stdout).isEqualTo("started\n");
    }

    @Test
    void veryLongOutputIsCut() throws Exception {
        SshConnection.SshResult result = ssh.runScript(connect(), "flood");

        assertThat(result.stdout.length()).isEqualTo(1_000_000);
        assertThat(result.exitCode).isZero();
    }

    @Test
    void aCharacterSplitAcrossReadsIsKept() throws Exception {
        SshConnection.SshResult result = ssh.runScript(connect(), "split-utf8");

        assertThat(result.stdout).isEqualTo("a".repeat(1023) + "é\n");
        assertThat(result.exitCode).isZero();
    }

    @Test
    void stdinIsSentAndClosed() throws Exception {
        SshConnection.SshResult result = ssh.runScriptWithTimeout(connect(), "echo-stdin", "héllo\n", 5_000);

        assertThat(result.stdout).isEqualTo("héllo\n");
        assertThat(result.exitCode).isZero();
    }

    @Test
    void aConnectionIsReusedAndEachPurposeHasItsOwn() throws Exception {
        Session first = connect();
        Session logs = ssh.connect(HOST, server.getPort(), USER, PASSWORD, fingerprint, SshConnection.LOG_PURPOSE);

        assertThat(connect()).isSameAs(first);
        assertThat(logs).isNotSameAs(first);
        assertThat(passwordAttempts).hasValue(2);

        ssh.invalidateCache(HOST, server.getPort(), USER, fingerprint, SshConnection.LOG_PURPOSE);

        assertThat(logs.isConnected()).isFalse();
        assertThat(first.isConnected()).isTrue();
    }

    @Test
    void aClosedOrDroppedConnectionIsReplaced() throws Exception {
        Session first = connect();
        ssh.closeConnection(HOST, server.getPort(), USER, fingerprint);
        Session second = connect();
        second.disconnect();
        Session third = connect();

        assertThat(first.isConnected()).isFalse();
        assertThat(second).isNotSameAs(first);
        assertThat(third).isNotSameAs(second);
        assertThat(third.isConnected()).isTrue();
    }

    @Test
    void anUncachedConnectionIsAlwaysNew() throws Exception {
        Session cached = connect();
        Session uncached = ssh.openUncached(HOST, server.getPort(), USER, PASSWORD, fingerprint);
        try {
            assertThat(uncached).isNotSameAs(cached);
        } finally {
            uncached.disconnect();
        }
    }

    @Test
    void sessionsOnDifferentPortsAreNotShared() throws Exception {
        SshServer other = SshServer.setUpDefaultServer();
        other.setHost(HOST);
        other.setPort(0); // another free port
        // Same host key: the two cache keys can then differ only by port.
        other.setKeyPairProvider(server.getKeyPairProvider());
        other.setPasswordAuthenticator(server.getPasswordAuthenticator());
        other.start();
        try {
            assertThat(ssh.readHostKeyFingerprint(HOST, other.getPort(), USER)).isEqualTo(fingerprint);
            Session first = ssh.connect(HOST, server.getPort(), USER, PASSWORD, fingerprint);
            Session second = ssh.connect(HOST, other.getPort(), USER, PASSWORD, fingerprint);

            assertThat(second).isNotSameAs(first);
            assertThat(first.isConnected()).isTrue();
            assertThat(second.isConnected()).isTrue();

            ssh.closeConnection(HOST, other.getPort(), USER, fingerprint);

            assertThat(second.isConnected()).isFalse();
            assertThat(first.isConnected()).isTrue();
        } finally {
            other.stop(true);
        }
    }

    /** Answers a "script name" in a fixed way. */
    private static final class FakeScript implements Command {
        private final String name;
        private OutputStream out;
        private OutputStream err;
        private ExitCallback exit;
        private InputStream in;

        FakeScript(String name) {
            this.name = name;
        }

        @Override
        public void setInputStream(InputStream in) {
            this.in = in;
        }

        @Override
        public void setOutputStream(OutputStream out) {
            this.out = out;
        }

        @Override
        public void setErrorStream(OutputStream err) {
            this.err = err;
        }

        @Override
        public void setExitCallback(ExitCallback exit) {
            this.exit = exit;
        }

        @Override
        public void start(ChannelSession channel, Environment environment) {
            Thread worker = new Thread(this::answer, "fake-script");
            worker.setDaemon(true);
            worker.start();
        }

        private void answer() {
            try {
                switch (name) {
                    case "succeed" -> finish("done\n", 0);
                    case "fail" -> finish("", 3);
                    case "write-errors" -> {
                        err.write("a secret in an error message\n".getBytes(StandardCharsets.UTF_8));
                        err.flush();
                        finish("normal\n", 0);
                    }
                    case "hang" -> {
                        out.write("started\n".getBytes(StandardCharsets.UTF_8));
                        out.flush();
                    }
                    case "split-utf8" -> {
                        byte[] e = "\u00e9".getBytes(StandardCharsets.UTF_8);
                        out.write("a".repeat(1023).getBytes(StandardCharsets.UTF_8));
                        out.write(e[0]);
                        out.flush();
                        Thread.sleep(300);
                        out.write(e[1]);
                        finish("\n", 0);
                    }
                    case "echo-stdin" -> finish(new String(in.readAllBytes(), StandardCharsets.UTF_8), 0);
                    case "flood" -> finish("x".repeat(1_500_000), 0);
                    default -> finish("", 127);
                }
            } catch (IOException e) {
                exit.onExit(1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                exit.onExit(1);
            }
        }

        private void finish(String output, int code) throws IOException {
            out.write(output.getBytes(StandardCharsets.UTF_8));
            out.flush();
            exit.onExit(code);
        }

        @Override
        public void destroy(ChannelSession channel) {}
    }
}
