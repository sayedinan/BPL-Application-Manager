package com.bpl.orderapp.admin.health;

import java.util.Arrays;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** The periods the availability bars can show. */
enum UptimeRange {
    /** 24 hourly bars for today, each cut into 12 slices. (Not exact on a day when the clocks change.) */
    DAY(24, 12),
    /** 7 daily bars, today and the 6 days before, each cut into 24 slices. */
    WEEK(7, 24),
    /** 30 daily bars, today and the 29 days before, each cut into 24 slices. */
    MONTH(30, 24);

    final int bars;
    final int slicesPerBar;

    UptimeRange(int bars, int slicesPerBar) {
        this.bars = bars;
        this.slicesPerBar = slicesPerBar;
    }

    /** The name used in the address, such as {@code week}. */
    String text() {
        return name().toLowerCase(Locale.ROOT);
    }

    static UptimeRange from(String text) {
        return Arrays.stream(values())
                .filter(range -> range.text().equals(text))
                .findFirst()
                .orElseThrow(
                        () -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "range must be day, week or month"));
    }
}
