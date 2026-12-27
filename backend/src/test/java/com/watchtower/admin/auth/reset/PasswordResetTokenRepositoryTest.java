package com.watchtower.admin.auth.reset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.watchtower.admin.user.User;
import com.watchtower.admin.user.UserRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class PasswordResetTokenRepositoryTest {

    @Autowired
    PasswordResetTokenRepository tokens;

    @Autowired
    UserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    private User newUser(String name) {
        User u = new User();
        u.setUsername(name);
        u.setPasswordHash("hash");
        u.setRole("USER");
        return users.saveAndFlush(u);
    }

    private PasswordResetToken newToken(User u, String hash) {
        PasswordResetToken t = new PasswordResetToken();
        t.setUserId(u.getId());
        t.setTokenHash(hash);
        t.setExpiresAt(Instant.now().plus(30, ChronoUnit.MINUTES));
        return tokens.saveAndFlush(t);
    }

    @Test
    void saveAndFindByHash() {
        User u = newUser("reset-a");
        String hash = "a".repeat(64);
        newToken(u, hash);

        PasswordResetToken found = tokens.findByTokenHash(hash).orElseThrow();
        assertEquals(u.getId(), found.getUserId());
        assertNull(found.getUsedAt());
        assertEquals(1, tokens.findByUserIdAndUsedAtIsNull(u.getId()).size());
    }

    @Test
    void deletingUserDeletesTokens() {
        User u = newUser("reset-b");
        newToken(u, "b".repeat(64));

        jdbc.update("DELETE FROM users WHERE id = ?", u.getId().toString());

        assertTrue(tokens.findByTokenHash("b".repeat(64)).isEmpty());
    }

    @Test
    void usedTokenIsExcludedFromUnused() {
        User u = newUser("reset-c");
        PasswordResetToken t = newToken(u, "c".repeat(64));
        t.setUsedAt(Instant.now());
        tokens.saveAndFlush(t);

        assertTrue(tokens.findByUserIdAndUsedAtIsNull(u.getId()).isEmpty());
    }
}
