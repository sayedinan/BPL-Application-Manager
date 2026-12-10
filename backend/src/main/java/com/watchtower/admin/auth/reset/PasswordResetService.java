package com.watchtower.admin.auth.reset;

import com.watchtower.admin.auth.PasswordPolicy;
import com.watchtower.admin.user.User;
import com.watchtower.admin.user.UserRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Issues and consumes single-use password reset tokens. Only the SHA-256 of a token is stored. */
@Service
public class PasswordResetService {

    static final Duration TOKEN_LIFETIME = Duration.ofMinutes(30);
    static final Duration COOLDOWN = Duration.ofSeconds(60);

    public record IssuedReset(String username, String email, String rawToken) {
        /** Without the token, so it cannot reach a log line by accident. */
        @Override
        public String toString() {
            return "IssuedReset[username=" + username + "]";
        }
    }

    /**
     * What {@link #issue} did. {@code reset} is set when a link was issued; otherwise {@code cooldownUsername}
     * is set when the request was skipped by the cooldown, and both are null for anything else.
     */
    public record IssueResult(IssuedReset reset, String cooldownUsername) {
        static IssueResult none() {
            return new IssueResult(null, null);
        }

        public boolean isEmpty() {
            return reset == null;
        }

        public boolean isCooldown() {
            return reset == null && cooldownUsername != null;
        }

        public IssuedReset orElseThrow() {
            if (reset == null) {
                throw new java.util.NoSuchElementException("no reset issued");
            }
            return reset;
        }
    }

    private final SecureRandom random = new SecureRandom();
    private final PasswordResetTokenRepository tokens;
    private final UserRepository users;
    private final BCryptPasswordEncoder encoder;
    private final Clock clock;

    public PasswordResetService(
            PasswordResetTokenRepository tokens, UserRepository users, BCryptPasswordEncoder encoder, Clock clock) {
        this.tokens = tokens;
        this.users = users;
        this.encoder = encoder;
        this.clock = clock;
    }

    /**
     * Empty (see {@link IssueResult}) if there is no such user, the user has no email, the email is shared by several users, or a link
     * was issued for the user in the last 60 seconds.
     */
    @Transactional
    public IssueResult issue(String usernameOrEmail) {
        if (usernameOrEmail == null || usernameOrEmail.isBlank()) {
            return IssueResult.none();
        }
        String input = usernameOrEmail.trim();
        // Legacy data may hold names that differ only in case: an exact match wins, else it must be unique.
        List<User> byName = users.findAllByUsernameIgnoreCase(input);
        Optional<User> found =
                byName.stream().filter(u -> u.getUsername().equals(input)).findFirst();
        if (found.isEmpty() && byName.size() == 1) {
            found = Optional.of(byName.get(0));
        }
        if (found.isEmpty() && byName.isEmpty()) {
            List<User> byEmail = users.findAllByEmailIgnoreCase(input);
            if (byEmail.size() == 1) {
                found = Optional.of(byEmail.get(0));
            }
        }
        if (found.isEmpty()
                || found.get().getEmail() == null
                || found.get().getEmail().isBlank()) {
            return IssueResult.none();
        }
        User user = found.get();

        Instant now = clock.instant();
        List<PasswordResetToken> open = tokens.findByUserIdAndUsedAtIsNull(user.getId());
        // A request made just after another one does nothing: no new link, and the earlier one stays valid.
        // This stops one account from being flooded with emails.
        Instant cooldownStart = now.minus(COOLDOWN);
        boolean tooSoon = open.stream()
                .anyMatch(
                        t -> now.isBefore(t.getExpiresAt()) && t.getCreatedAt().isAfter(cooldownStart));
        if (tooSoon) {
            return new IssueResult(null, user.getUsername());
        }
        for (PasswordResetToken old : open) {
            old.setUsedAt(now);
            tokens.save(old);
        }

        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        PasswordResetToken token = new PasswordResetToken();
        token.setUserId(user.getId());
        token.setTokenHash(sha256Hex(raw));
        token.setCreatedAt(now);
        token.setExpiresAt(now.plus(TOKEN_LIFETIME));
        tokens.save(token);
        return new IssueResult(new IssuedReset(user.getUsername(), user.getEmail(), raw), null);
    }

    /**
     * Sets the new password and marks the token used.
     *
     * <p>{@code noRollbackFor} keeps a weak-password rejection from marking a joining outer
     * transaction rollback-only; nothing has been written by then.
     *
     * @return the username
     * @throws InvalidResetTokenException unknown, used or expired token
     * @throws WeakPasswordException the password fails the policy; the token stays usable
     */
    @Transactional(noRollbackFor = WeakPasswordException.class)
    public String consume(String rawToken, String newPassword) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new InvalidResetTokenException();
        }
        // Double use is safe because SQLite runs with transaction_mode=IMMEDIATE (JDBC URL): writers serialize.
        Instant now = clock.instant();
        PasswordResetToken token = tokens.findByTokenHash(sha256Hex(rawToken))
                .filter(t -> t.getUsedAt() == null && now.isBefore(t.getExpiresAt()))
                .orElseThrow(InvalidResetTokenException::new);
        User user = users.findById(token.getUserId()).orElseThrow(InvalidResetTokenException::new);

        String weakness = PasswordPolicy.weakness(newPassword, user.getUsername());
        if (weakness != null) {
            throw new WeakPasswordException("New password " + weakness);
        }

        user.setPasswordHash(encoder.encode(newPassword));
        user.setMustChangePassword(false);
        users.save(user);
        token.setUsedAt(now);
        tokens.save(token);
        return user.getUsername();
    }

    static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
