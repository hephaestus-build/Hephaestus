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
        jdbc.update("DELETE FROM review_history WHERE id = 1");
        if (since != null) jdbc.update("INSERT INTO review_history (id, since) VALUES (1, ?)", Timestamp.from(since));
    }
}
