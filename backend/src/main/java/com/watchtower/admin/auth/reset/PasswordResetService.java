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

    public record IssuedReset(String username, String email, String rawToken) {}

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

    /** Empty if there is no such user, the user has no email, or the email is shared by several users. */
    @Transactional
    public Optional<IssuedReset> issue(String usernameOrEmail) {
        if (usernameOrEmail == null || usernameOrEmail.isBlank()) {
            return Optional.empty();
        }
        String input = usernameOrEmail.trim();
        Optional<User> found = users.findByUsernameIgnoreCase(input);
        if (found.isEmpty()) {
            List<User> byEmail = users.findAllByEmailIgnoreCase(input);
            if (byEmail.size() == 1) {
                found = Optional.of(byEmail.get(0));
            }
        }
        if (found.isEmpty()
                || found.get().getEmail() == null
                || found.get().getEmail().isBlank()) {
            return Optional.empty();
        }
        User user = found.get();

        Instant now = clock.instant();
        for (PasswordResetToken old : tokens.findByUserIdAndUsedAtIsNull(user.getId())) {
            old.setUsedAt(now);
            tokens.save(old);
        }

        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        PasswordResetToken token = new PasswordResetToken();
        token.setUserId(user.getId());
        token.setTokenHash(sha256Hex(raw));
        token.setExpiresAt(now.plus(TOKEN_LIFETIME));
        tokens.save(token);
        return Optional.of(new IssuedReset(user.getUsername(), user.getEmail(), raw));
    }

    /**
     * Sets the new password and marks the token used.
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
