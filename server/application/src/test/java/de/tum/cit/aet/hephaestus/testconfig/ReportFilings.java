package de.tum.cit.aet.hephaestus.testconfig;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** The filing of a report that somebody sent. The database admits a model call for it only while it waits for its draft. */
public final class ReportFilings {
    private ReportFilings() {}

    public static void in(JdbcTemplate jdbc, String state, UUID report) {
        jdbc.update("""
                INSERT INTO product_feedback_filing (feedback_id, state, allow_public, risk_latch, attempt,
                    next_attempt_at, input_tokens, output_tokens, created_at, updated_at, file_disclosed)
                VALUES (?, ?, true, false, 1, now(), 0, 0, now(), now(), true)
                """, report, state);
    }
}
