package com.bpl.orderapp.admin.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;

@ExtendWith(OutputCaptureExtension.class)
class AbsoluteSessionLifetimeFilterTest {

    private static MockHttpSession run(Duration sessionAge, boolean withSession) throws Exception {
        // A long id: Spring's default ids are small numbers that other log lines could contain.
        MockHttpSession session = new MockHttpSession(null, "session-id-0123456789abcdef");
        // The session was created "now"; the filter's clock is sessionAge later.
        Clock later =
                Clock.fixed(Instant.ofEpochMilli(session.getCreationTime()).plus(sessionAge), ZoneOffset.UTC);
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (withSession) request.setSession(session);
        new AbsoluteSessionLifetimeFilter(later)
                .doFilter(request, new MockHttpServletResponse(), new MockFilterChain());
        return session;
    }

    @Test
    void sessionYoungerThanTheCap_isLeftAlone() throws Exception {
        assertThat(run(Duration.ofDays(89), true).isInvalid()).isFalse();
    }

    @Test
    void sessionOlderThanTheCap_isInvalidated_evenIfRecentlyUsed() throws Exception {
        assertThat(run(Duration.ofDays(91), true).isInvalid()).isTrue();
    }

    /** A session id works like a password while the session lives, so logs must not hold one. */
    @Test
    void anExpiredSessionIsLoggedWithoutItsId(CapturedOutput output) throws Exception {
        MockHttpSession session = run(Duration.ofDays(91), true);

        assertThat(output.getAll()).contains("absolute lifetime");
        assertThat(output.getAll()).doesNotContain(session.getId());
    }

    @Test
    void requestWithoutASession_passesThroughWithoutCreatingOne() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockFilterChain chain = new MockFilterChain();
        new AbsoluteSessionLifetimeFilter().doFilter(request, new MockHttpServletResponse(), chain);
        assertThat(request.getSession(false)).isNull();
        assertThat(chain.getRequest()).isNotNull();
    }
}
