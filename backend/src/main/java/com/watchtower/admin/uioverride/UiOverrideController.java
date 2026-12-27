package com.watchtower.admin.uioverride;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The overrides that exist, by key. Read on every request, so a database change shows at once. */
@RestController
@RequestMapping("/api/v1")
public class UiOverrideController {

    /** Readable without a session: only the texts and names the sign-in and password pages show. */
    static final List<String> PUBLIC_KEYS = List.of(
            "authPage.headline.first",
            "authPage.headline.second",
            "authPage.tagline",
            "signIn.title",
            "signIn.intro",
            "signIn.label.username",
            "signIn.label.password",
            "signIn.label.rememberMe",
            "signIn.button.signingIn",
            "signIn.button.signIn",
            "signIn.link.forgotPassword",
            "forgotPassword.title",
            "forgotPassword.intro",
            "forgotPassword.label.usernameOrEmail",
            "forgotPassword.button.sending",
            "forgotPassword.button.send",
            "forgotPassword.link.back",
            "resetPassword.title",
            "resetPassword.intro",
            "resetPassword.label.newPassword",
            "resetPassword.label.confirmPassword",
            "resetPassword.button.saving",
            "resetPassword.button.save",
            "resetPassword.link.newLink",
            "changePassword.title",
            "changePassword.intro",
            "changePassword.label.currentPassword",
            "changePassword.label.newPassword",
            "changePassword.label.confirmPassword",
            "changePassword.button.saving",
            "changePassword.button.save",
            "theme.toLight",
            "theme.toDark",
            "passwordField.show",
            "passwordField.hide");

    private final NamedParameterJdbcTemplate jdbc;

    public UiOverrideController(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/ui-overrides")
    public Map<String, String> list() {
        return read("SELECT key, value FROM ui_override ORDER BY key", Map.of());
    }

    @GetMapping("/public/ui-overrides")
    public Map<String, String> listPublic() {
        return read(
                "SELECT key, value FROM ui_override WHERE key IN (:keys) ORDER BY key", Map.of("keys", PUBLIC_KEYS));
    }

    private Map<String, String> read(String sql, Map<String, ?> parameters) {
        Map<String, String> overrides = new LinkedHashMap<>();
        jdbc.query(sql, parameters, row -> {
            overrides.put(row.getString("key"), row.getString("value"));
        });
        return overrides;
    }
}
