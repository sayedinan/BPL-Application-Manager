package com.watchtower.admin.auth.reset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.watchtower.admin.user.User;
import com.watchtower.admin.user.UserRepository;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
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
    EntityManager em;

    @Autowired
    JdbcTemplate jdbc;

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
        PasswordResetService.IssuedReset r = service.issue("Inan").orElseThrow();
        assertEquals("inan", r.username());
        assertEquals("inan@example.com", r.email());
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
        clock.now = clock.now.plusSeconds(61);
        String second = service.issue("twice").orElseThrow().rawToken();
        assertThrows(InvalidResetTokenException.class, () -> service.consume(first, STRONG));
        assertEquals("twice", service.consume(second, STRONG));
    }

    @Test
    void issue_within60Seconds_isSilentlyEmpty_andFirstTokenStillWorks() {
        user("cool", "c@example.com");
        String first = service.issue("cool").orElseThrow().rawToken();
        clock.now = clock.now.plusSeconds(59);

        PasswordResetService.IssueResult skipped = service.issue("cool");
        assertTrue(skipped.isEmpty());
        assertTrue(skipped.isCooldown());
        assertEquals("cool", skipped.cooldownUsername());

        assertEquals("cool", service.consume(first, STRONG));
    }

    @Test
    void issue_after61Seconds_issuesNewAndCancelsOld() {
        user("cool2", "c2@example.com");
        String first = service.issue("cool2").orElseThrow().rawToken();
        clock.now = clock.now.plusSeconds(61);

        String second = service.issue("cool2").orElseThrow().rawToken();

        assertThrows(InvalidResetTokenException.class, () -> service.consume(first, STRONG));
        assertEquals("cool2", service.consume(second, STRONG));
    }

    @Test
    void issuedReset_toString_omitsTheToken() {
        var issued = new PasswordResetService.IssuedReset("u", "u@example.com", "secret-raw-token");
        assertTrue(!issued.toString().contains("secret-raw-token"));
    }

    @Test
    void consume_validToken_changesPasswordAndMarksUsed() {
        user("valid", "v@example.com");
        String raw = service.issue("valid").orElseThrow().rawToken();

        assertEquals("valid", service.consume(raw, STRONG));
        em.flush();
        em.clear();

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
        String hashBefore = users.findByUsername("weakling").orElseThrow().getPasswordHash();
        assertThrows(WeakPasswordException.class, () -> service.consume(raw, "Password-12345"));
        em.flush();
        em.clear();
        assertEquals(hashBefore, users.findByUsername("weakling").orElseThrow().getPasswordHash());
        assertEquals("weakling", service.consume(raw, STRONG));
    }

    @Test
    void consume_unknownToken_throwsInvalid() {
        assertThrows(InvalidResetTokenException.class, () -> service.consume("nope", STRONG));
    }

    @Test
    void consume_exactlyAt30Minutes_throwsInvalid() {
        user("edge1", "e1@example.com");
        String raw = service.issue("edge1").orElseThrow().rawToken();
        clock.now = clock.now.plus(Duration.ofMinutes(30));
        assertThrows(InvalidResetTokenException.class, () -> service.consume(raw, STRONG));
    }

    @Test
    void consume_at29m59s_succeeds() {
        user("edge2", "e2@example.com");
        String raw = service.issue("edge2").orElseThrow().rawToken();
        clock.now = clock.now.plus(Duration.ofMinutes(29).plusSeconds(59));
        assertEquals("edge2", service.consume(raw, STRONG));
    }

    @Test
    void consume_nullOrBlankToken_throwsInvalid() {
        assertThrows(InvalidResetTokenException.class, () -> service.consume(null, STRONG));
        assertThrows(InvalidResetTokenException.class, () -> service.consume("  ", STRONG));
    }

    @Test
    void issue_caseDuplicateUsernames_exactCaseWinsElseEmpty() {
        // Legacy data: V2 triggers only block new clashes, so drop the insert trigger to build the pair.
        jdbc.execute("DROP TRIGGER users_username_nocase_insert");
        user("Admin", "upper@example.com");
        user("admin", "lower@example.com");

        assertTrue(service.issue("ADMIN").isEmpty());
        assertEquals("upper@example.com", service.issue("Admin").orElseThrow().email());
        assertEquals("lower@example.com", service.issue("admin").orElseThrow().email());
    }
}
