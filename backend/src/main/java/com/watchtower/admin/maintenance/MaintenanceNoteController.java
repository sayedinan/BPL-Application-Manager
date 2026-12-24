package com.watchtower.admin.maintenance;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The suggested notes in the maintenance dialog. */
@RestController
public class MaintenanceNoteController {

    private final JdbcTemplate jdbc;

    public MaintenanceNoteController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/v1/maintenance-notes")
    public List<String> list() {
        return jdbc.queryForList("SELECT note FROM maintenance_note_option ORDER BY id", String.class);
    }
}
