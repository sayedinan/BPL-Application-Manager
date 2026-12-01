package com.bpl.orderapp.admin.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * How passwords are hashed for {@code users.password_hash} (SPEC section 8.1). Passwords are hashed
 * with bcrypt, which cannot be reversed; sign-in, user management and the first-admin setup all use
 * this one bean. Strength 10 is the Spring Security default.
 */
@Configuration
public class PasswordEncoderConfig {

    @Bean
    public BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10);
    }
}
