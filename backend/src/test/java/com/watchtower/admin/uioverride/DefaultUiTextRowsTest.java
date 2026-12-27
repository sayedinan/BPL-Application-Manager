package com.watchtower.admin.uioverride;

import static org.assertj.core.api.Assertions.assertThat;

import com.watchtower.admin.support.TestApp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;

/** A new database already holds every interface text and icon, so each can be edited in the table. */
class DefaultUiTextRowsTest {

    /**
     * Fails when {@code uiText.ts} gains a key that no migration adds. Add it in a new migration, never in
     * an applied one. Gradle does not see frontend changes, so use {@code --rerun} after one.
     */
    @Test
    void everyKeyHasARow(@TempDir Path dir) throws IOException {
        Path uiText = Path.of("..", "frontend", "src", "lib", "uiText.ts");
        List<String> expected = Pattern.compile("(?m)^  '([A-Za-z0-9.]+)':")
                .matcher(Files.readString(uiText))
                .results()
                .map(key -> key.group(1))
                .filter(key -> !key.equals("maintenance.icon")) // no icon by default, and a value cannot be blank
                .toList();

        try (TestApp app = new TestApp(dir)) {
            List<String> keys =
                    app.ctx.getBean(JdbcTemplate.class).queryForList("SELECT key FROM ui_override", String.class);
            assertThat(keys).containsExactlyInAnyOrderElementsOf(expected);
        }
    }
}
