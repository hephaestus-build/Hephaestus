package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Instant;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

class PracticesWorkspacePurgeAdapterTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

    @Autowired
    PracticesWorkspacePurgeAdapter purge;

    @Autowired
    OwnerScope owners;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    JdbcClient jdbc;

    @Test
    void purgeDeletesFinalRowsOnlyForItsWorkspace() {
        var mine = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        var other = data.check(data.scenario(), CheckOutcome.MET, Instant.now());
        // One transaction never changes its workspace, so the purge has one of its own.
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(mine.getWorkspaceId());
            purge.deleteWorkspaceData(mine.getWorkspaceId());
        });
        assertThat(jdbc.sql("SELECT EXISTS(SELECT 1 FROM review_check WHERE workspace_id=:ws AND id=:id)")
                        .param("ws", mine.getWorkspaceId())
                        .param("id", mine.getId())
                        .query(Boolean.class)
                        .single())
                .isFalse();
        assertThat(jdbc.sql("SELECT EXISTS(SELECT 1 FROM review_check WHERE workspace_id=:ws AND id=:id)")
                        .param("ws", other.getWorkspaceId())
                        .param("id", other.getId())
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(jdbc.sql("SELECT EXISTS(SELECT 1 FROM review WHERE workspace_id=:ws AND id=:id)")
                        .param("ws", mine.getWorkspaceId())
                        .param("id", mine.getReviewId())
                        .query(Boolean.class)
                        .single())
                .isFalse();
        assertThat(jdbc.sql("SELECT EXISTS(SELECT 1 FROM review WHERE workspace_id=:ws AND id=:id)")
                        .param("ws", other.getWorkspaceId())
                        .param("id", other.getReviewId())
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    @Test
    @Transactional("fixtureTransactionManager")
    void shouldDeleteARunningReviewAndKeepTheChargeOfItsOpenCall() {
        long workspace = scenario.workspace().getId();
        var review = data.activeReview(
                scenario,
                Objects.requireNonNull(scenario.account().getId()),
                ReviewStatus.RUNNING,
                Instant.now(),
                null);
        data.openRun(review);
        var call = data.openCall(review);
        var measured = data.openCall(review);
        jdbc.sql("UPDATE llm_usage_event SET call_state='SETTLED',cost_usd=0.15 WHERE id=:id AND workspace_id=:ws")
                .param("id", measured)
                .param("ws", workspace)
                .update();

        purge.deleteWorkspaceData(workspace);

        assertThat(jdbc.sql("SELECT count(*) FROM review WHERE workspace_id=:ws")
                        .param("ws", workspace)
                        .query(Long.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql(
                                "SELECT call_state,review_id,cost_bound_usd=0.25 AS bounded FROM llm_usage_event WHERE id=:id")
                        .param("id", call)
                        .query()
                        .singleRow())
                .containsEntry("call_state", "SETTLED")
                .containsEntry("review_id", null)
                .containsEntry("bounded", true);
        assertThat(jdbc.sql("""
                        SELECT review_id IS NULL AND call_state='SETTLED' AND cost_usd=0.15
                        FROM llm_usage_event WHERE id=:id AND workspace_id=:ws
                        """)
                        .param("id", measured)
                        .param("ws", workspace)
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }
}
