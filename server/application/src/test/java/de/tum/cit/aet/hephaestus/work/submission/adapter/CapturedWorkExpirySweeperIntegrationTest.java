package de.tum.cit.aet.hephaestus.work.submission.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.review.PrivateReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The end by age of the work that members captured, through the owner function that the hourly job calls. */
class CapturedWorkExpirySweeperIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TeamStorageData submitted;

    @Autowired
    private CapturedWorkExpirySweeper sweeper;

    @Test
    void shouldDeleteEachDueVersionInBatchesAndItsWorkWithTheLastOne() {
        var scenario = data.scenario();
        long workspace = Objects.requireNonNull(scenario.workspace().getId());
        long account = Objects.requireNonNull(scenario.account().getId());
        var rows = new PrivateReviewRows(jdbc, transactions, submitted);
        var kept = rows.review(
                scenario, account, "A board that stays", Instant.now().minusSeconds(3600));
        // One more than a call of the owner function deletes, so the run has to call again.
        int due = CapturedWorkExpirySweeper.BATCH + 1;
        for (int sequence = 2; sequence < 2 + due; sequence++) rows.expire(copy(kept.versionId(), sequence));
        var gone = rows.review(
                data.onOtherWork(scenario),
                account,
                "An ended board",
                Instant.now().minusSeconds(3600));
        rows.expire(gone.versionId());

        sweeper.sweepNow();

        var owner = PostgreSQLTestContainer.ownerJdbc();
        assertThat(owner.queryForList("SELECT id FROM captured_version WHERE workspace_id = ?", UUID.class, workspace))
                .containsExactly(kept.versionId());
        assertThat(owner.queryForList("SELECT id FROM captured_work WHERE workspace_id = ?", Long.class, workspace))
                .containsExactly(kept.workId());
    }

    /** One more version of the same work. */
    private static UUID copy(UUID version, int sequence) {
        UUID copy = UUID.randomUUID();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO captured_version(id, workspace_id, account_id, work_id, sequence_number,"
                                + " request_key, title, content, content_sha256, normalizer_id, normalizer_version, extent,"
                                + " captured_at, expires_at) SELECT ?, workspace_id, account_id, work_id, ?,"
                                + " gen_random_uuid(), title, content, content_sha256, normalizer_id,"
                                + " normalizer_version, extent, captured_at, expires_at FROM captured_version WHERE id = ?",
                        copy,
                        sequence,
                        version);
        return copy;
    }
}
