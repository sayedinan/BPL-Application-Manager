package com.bpl.orderapp.admin.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Locale;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class NotificationTimeFormatterTest {

    private Locale original;

    @BeforeEach
    void rememberLanguage() {
        original = Locale.getDefault();
    }

    @AfterEach
    void restoreLanguage() {
        Locale.setDefault(original);
    }

    @Test
    void timesAreInDhakaTimeWithEnglishWords() {
        assertThat(NotificationTimeFormatter.format(Instant.parse("2026-09-28T11:28:00Z")))
                .isEqualTo("28 Sep 2026, 5:28 PM (GMT+6)");
    }

    /** A server set to another language must still send the same words. */
    @Test
    void theServersLanguageDoesNotChangeTheWords() {
        Locale.setDefault(Locale.forLanguageTag("bn-BD"));

        assertThat(NotificationTimeFormatter.format(Instant.parse("2026-09-28T11:28:00Z")))
                .isEqualTo("28 Sep 2026, 5:28 PM (GMT+6)");
    }
}
