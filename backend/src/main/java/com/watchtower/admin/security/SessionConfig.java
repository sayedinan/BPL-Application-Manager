package com.watchtower.admin.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;

/**
 * The session cookie, named {@code SESSION}. Page scripts cannot read it (HttpOnly) and it is not sent
 * with requests from other sites (SameSite). Without "remember me" it ends with the browser; with it, it
 * lasts 30 days.
 */
@Configuration
public class SessionConfig {

    /** Request attribute set by AuthController when "remember me" is ticked. */
    public static final String REMEMBER_ME_ATTR = "WATCHTOWER_REMEMBER_ME";

    /**
     * Session attribute marking a session as "remember me". The WebSocket
     * browser-closed detector must not delete these sessions.
     */
    public static final String REMEMBER_ME_SESSION_ATTR = "WATCHTOWER_REMEMBER_ME_SESSION";

    /** A "remember me" cookie lives as long as the server keeps the session idle (see AuthController). */
    private static final int REMEMBER_ME_COOKIE_SECONDS = 30 * 24 * 60 * 60;

    @Bean
    public CookieSerializer cookieSerializer(
            @Value("${spring.session.cookie.secure:false}") boolean secure,
            @Value("${spring.session.cookie.same-site:Strict}") String sameSite) {
        DefaultCookieSerializer plain = newSerializer(secure, sameSite);
        plain.setRememberMeRequestAttribute(REMEMBER_ME_ATTR);
        // The stock serializer writes a remember-me cookie with the longest possible
        // lifetime, which browsers cap at about 400 days. A second serializer with a fixed
        // lifetime is used for those requests only; session cookies stay session cookies.
        DefaultCookieSerializer remembered = newSerializer(secure, sameSite);
        remembered.setCookieMaxAge(REMEMBER_ME_COOKIE_SECONDS);
        return new CookieSerializer() {
            @Override
            public void writeCookieValue(CookieValue value) {
                boolean remember = value.getRequest().getAttribute(REMEMBER_ME_ATTR) != null;
                (remember ? remembered : plain).writeCookieValue(value);
            }

            @Override
            public java.util.List<String> readCookieValues(jakarta.servlet.http.HttpServletRequest request) {
                return plain.readCookieValues(request);
            }
        };
    }

    private static DefaultCookieSerializer newSerializer(boolean secure, String sameSite) {
        DefaultCookieSerializer s = new DefaultCookieSerializer();
        s.setCookieName("SESSION");
        s.setCookiePath("/");
        s.setUseHttpOnlyCookie(true);
        s.setUseSecureCookie(secure);
        s.setSameSite(sameSite);
        return s;
    }
}
