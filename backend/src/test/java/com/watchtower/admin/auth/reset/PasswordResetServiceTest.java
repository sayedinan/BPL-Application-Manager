package com.watchtower.admin.auth.reset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.watchtower.admin.user.User;
import com.watchtower.admin.user.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import({PasswordResetService.class, PasswordResetServiceTest.Config.class})
class PasswordResetServiceTest {

    static final String STRONG = "Zebra-Quartz-Lamp-42x";

    /** A clock the test can move forward. */
    static class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-09T10:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @TestConfiguration
    static class Config {
        @Bean
        MutableClock mutableClock() {
            return new MutableClock();
        }

        @Bean
        Clock clock(MutableClock c) {
            return c;
        }

        @Bean
        BCryptPasswordEncoder encoder() {
            return new BCryptPasswordEncoder(4);
        }
    }

    @Autowired
    PasswordResetService service;

    @Autowired
    PasswordResetTokenRepository tokens;

    @Autowired
    UserRepository users;

    @Autowired
    MutableClock clock;

    @Autowired
    BCryptPasswordEncoder encoder;

    private User user(String name, String email) {
        User u = new User();
        u.setUsername(name);
        u.setPasswordHash(encoder.encode("Old-password-1"));
        u.setRole("USER");
        u.setEmail(email);
        u.setMustChangePassword(true);
        return users.saveAndFlush(u);
    }

    @Test
    void issue_unknownUser_returnsEmpty() {
        assertTrue(service.issue("nobody").isEmpty());
    }

    @Test
    void issue_userWithoutEmail_returnsEmpty() {
        user("noemail", null);
        assertTrue(service.issue("noemail").isEmpty());
    }

    @Test
    void issue_matchesUsernameCaseInsensitively() {
        user("inan", "inan@example.com");
        Optional<PasswordResetService.IssuedReset> r = service.issue("Inan");
        assertTrue(r.isPresent());
        assertEquals("inan", r.get().username());
        assertEquals("inan@example.com", r.get().email());
    }

    @Test
    void issue_byEmail_matchesOneUser() {
        user("emailer", "e@example.com");
        assertEquals("emailer", service.issue("E@example.com").orElseThrow().username());
    }

    @Test
    void issue_duplicateEmail_returnsEmpty() {
        user("dup1", "same@example.com");
        user("dup2", "same@example.com");
        assertTrue(service.issue("same@example.com").isEmpty());
    }

    @Test
    void issue_storesOnlyHash() {
        user("hashed", "h@example.com");
        String raw = service.issue("hashed").orElseThrow().rawToken();
        assertTrue(raw.matches("[A-Za-z0-9_-]{43}"));
        assertTrue(tokens.findAll().stream().noneMatch(t -> t.getTokenHash().equals(raw)));
        assertTrue(tokens.findByTokenHash(PasswordResetService.sha256Hex(raw)).isPresent());
    }

    @Test
    void issue_twice_oldTokenRejected() {
        user("twice", "t@example.com");
        String first = service.issue("twice").orElseThrow().rawToken();
        String second = service.issue("twice").orElseThrow().rawToken();
        assertThrows(InvalidResetTokenException.class, () -> service.consume(first, STRONG));
        assertEquals("twice", service.consume(second, STRONG));
    }

    @Test
    void consume_validToken_changesPasswordAndMarksUsed() {
        user("valid", "v@example.com");
        String raw = service.issue("valid").orElseThrow().rawToken();

        assertEquals("valid", service.consume(raw, STRONG));

        User u = users.findByUsername("valid").orElseThrow();
        assertTrue(encoder.matches(STRONG, u.getPasswordHash()));
        assertFalse(u.isMustChangePassword());
        PasswordResetToken t =
                tokens.findByTokenHash(PasswordResetService.sha256Hex(raw)).orElseThrow();
        assertNotNull(t.getUsedAt());
    }

    @Test
    void consume_secondUse_throwsInvalid() {
        user("once", "o@example.com");
        String raw = service.issue("once").orElseThrow().rawToken();
        service.consume(raw, STRONG);
        assertThrows(InvalidResetTokenException.class, () -> service.consume(raw, "Another-Strong-Pw-77"));
    }

    @Test
    void consume_after30Minutes_throwsInvalid() {
        user("late", "l@example.com");
        String raw = service.issue("late").orElseThrow().rawToken();
        clock.now = clock.now.plus(Duration.ofMinutes(30).plusSeconds(1));
        assertThrows(InvalidResetTokenException.class, () -> service.consume(raw, STRONG));
    }

    @Test
    void consume_weakPassword_throwsAndTokenStillUsable() {
        user("weakling", "w@example.com");
        String raw = service.issue("weakling").orElseThrow().rawToken();
        assertThrows(WeakPasswordException.class, () -> service.consume(raw, "Password-12345"));
        assertEquals("weakling", service.consume(raw, STRONG));
    }

    @Test
    void consume_unknownToken_throwsInvalid() {
        assertThrows(InvalidResetTokenException.class, () -> service.consume("nope", STRONG));
    }
}
