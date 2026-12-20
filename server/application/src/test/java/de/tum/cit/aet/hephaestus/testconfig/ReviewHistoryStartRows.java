package de.tum.cit.aet.hephaestus.testconfig;

import java.sql.Timestamp;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/** The time that the upgrade writes, from which a review is context for later reviews. */
public final class ReviewHistoryStartRows {

    private ReviewHistoryStartRows() {}

    /** Null restores an instance whose every review is context. */
    public static void set(JdbcTemplate jdbc, @Nullable Instant since) {
        jdbc.update(
                "INSERT INTO instance_settings(id, silent_mode_engaged, review_history_since, version)"
                        + " VALUES (1, TRUE, ?, 0)"
                        + " ON CONFLICT (id) DO UPDATE SET review_history_since = EXCLUDED.review_history_since",
                since == null ? null : Timestamp.from(since));
    }
}
