package de.tum.cit.aet.hephaestus.testconfig;

import java.sql.Timestamp;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The time that the upgrade writes, from which a review is context for later reviews. */
public final class ReviewHistoryStartRows {

    private ReviewHistoryStartRows() {}

    /** Reads as an instance whose reviews are context from {@code since}, which no other test sees. */
    public static void during(
            PlatformTransactionManager transactions, JdbcTemplate jdbc, Instant since, Runnable read) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            status.setRollbackOnly();
            set(jdbc, since);
            read.run();
        });
    }

    /** Null restores an instance whose every review is context. */
    public static void set(JdbcTemplate jdbc, @Nullable Instant since) {
        jdbc.update("DELETE FROM review_history WHERE id = 1");
        if (since != null) jdbc.update("INSERT INTO review_history (id, since) VALUES (1, ?)", Timestamp.from(since));
    }
}
