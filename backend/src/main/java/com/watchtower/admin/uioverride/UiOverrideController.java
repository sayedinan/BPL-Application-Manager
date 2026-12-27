package com.watchtower.admin.uioverride;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The overrides that exist, by key. Read on every request, so a database change shows at once. */
@RestController
public class UiOverrideController {

    private final JdbcTemplate jdbc;

    public UiOverrideController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/v1/ui-overrides")
    public Map<String, String> list() {
        Map<String, String> overrides = new LinkedHashMap<>();
        jdbc.query("SELECT key, value FROM ui_override ORDER BY key", row -> {
            overrides.put(row.getString("key"), row.getString("value"));
        });
        return overrides;
    }
}
