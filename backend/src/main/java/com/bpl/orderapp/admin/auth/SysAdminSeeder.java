package com.bpl.orderapp.admin.auth;

import com.bpl.orderapp.admin.user.TemporaryPassword;
import com.bpl.orderapp.admin.user.User;
import com.bpl.orderapp.admin.user.UserRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * At startup, creates the first Sys.Admin account if there is none.
 *
 * <p>Its password is random and must be changed at the first sign-in. It is written to a file (setting
 * {@code app.bootstrap.sysadmin.password-file}) that only its owner can read, where the file system
 * supports that. It is never logged, because logs are copied and kept widely. On a later start the file
 * is deleted once no Sys.Admin who still has to change their password can sign in with it.
 *
 * <p>The username comes from {@code app.bootstrap.sysadmin.username} (default {@code admin}). If an
 * account without the Sys.Admin role already has that name, a separate recovery account is created.
 * Creating the account is not audited.
 */
@Component
public class SysAdminSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SysAdminSeeder.class);

    private final BCryptPasswordEncoder encoder;
    private final String username;
    private final UserRepository userRepository;
    private final Path passwordFile;

    public SysAdminSeeder(
            BCryptPasswordEncoder encoder,
            @Value("${app.bootstrap.sysadmin.username:admin}") String username,
            @Value("${app.bootstrap.sysadmin.password-file:./data/initial-admin-password.txt}") String passwordFile,
            UserRepository userRepository) {
        this.encoder = encoder;
        this.username = username;
        this.passwordFile = Path.of(passwordFile).toAbsolutePath();
        this.userRepository = userRepository;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        if (userRepository.countByRole("SYS_ADMIN") > 0) {
            log.info("SysAdmin seed skipped: user '{}' already exists.", username);
            removeUsedPasswordFile();
            return;
        }

        String cleartext = TemporaryPassword.generate();

        String hash = encoder.encode(cleartext);

        User admin = new User();
        // The name can be taken if every Sys.Admin was demoted. Never take over that
        // account: make a clearly named recovery one beside it.
        String name = freeUsername();
        admin.setUsername(name);
        admin.setPasswordHash(hash);
        admin.setRole("SYS_ADMIN");
        admin.setMustChangePassword(true);
        writePrivateFile(cleartext);
        userRepository.save(admin);

        // The password itself is never logged: logs are copied and kept widely.
        log.info(
                "Sys.Admin '{}' created. The initial password is in {}. Sign in, change it, "
                        + "then delete that file.",
                name,
                passwordFile);
    }

    private String freeUsername() {
        if (!userRepository.existsByUsernameIgnoreCase(username)) {
            return username;
        }
        String candidate = username + "-recovery";
        for (int i = 2; userRepository.existsByUsernameIgnoreCase(candidate); i++) {
            candidate = username + "-recovery-" + i;
        }
        return candidate;
    }

    /** Readable by the owner only, where the file system supports it (Linux in production). */
    private void writePrivateFile(String password) throws IOException {
        Files.createDirectories(passwordFile.getParent());
        Files.deleteIfExists(passwordFile);
        if (passwordFile.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Files.createFile(
                    passwordFile, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        }
        Files.writeString(passwordFile, password + System.lineSeparator());
    }

    /** On a later start, drop the file if its password is no longer the initial one. */
    private void removeUsedPasswordFile() {
        if (!Files.exists(passwordFile)) {
            return;
        }
        try {
            String password = Files.readString(passwordFile).strip();
            boolean stillWorks = userRepository.findByRole("SYS_ADMIN").stream()
                    .anyMatch(u -> u.isMustChangePassword() && encoder.matches(password, u.getPasswordHash()));
            if (!stillWorks) {
                Files.delete(passwordFile);
                log.info("Deleted the used initial password file {}", passwordFile);
            }
        } catch (IOException e) {
            log.warn("Could not check or delete {}; delete it by hand once the password is changed", passwordFile, e);
        }
    }
}
