package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.integration.scm.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class ProductFeedbackRestoreScopeIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private FileIssueQueue queue;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldCheckAFilingAndAPublishUsingTheReportCreationTime() {
        UUID reportId = UUID.randomUUID();
        Instant reportCreated = Instant.parse("2026-01-01T00:00:00Z");
        Instant requested = Instant.parse("2026-01-03T00:00:00Z");
        var repository = new ProductFeedbackIssues.Repository(1L, "R1", "fixture/reports", 1L, true);

        transactions.executeWithoutResult(status -> {
            jdbc.update("""
                INSERT INTO restore_barrier (id, held_since, lifted_at, lift_counts)
                     VALUES (1, TIMESTAMPTZ '2026-01-02 00:00:00+00', TIMESTAMPTZ '2026-01-02 01:00:00+00', '{}')
                ON CONFLICT (id) DO UPDATE SET held_since = excluded.held_since,
                     lifted_at = excluded.lifted_at, lift_counts = excluded.lift_counts
                """);
            queue.enqueue(new FileIssueAdapter.Payload(reportId, 1, repository, requested, null), null, reportCreated);
            queue.publish(reportId, requested, null, reportCreated);

            assertThat(jdbc.queryForList("""
                    SELECT kind || ':' || restore_outcome FROM agent_action WHERE lane_key = ?
                    """, String.class, FileIssueAdapter.lane(reportId)))
                    .containsExactlyInAnyOrder("FILE_ISSUE:PENDING", "PUBLISH_REPORT:PENDING");
            status.setRollbackOnly();
        });
    }
}
