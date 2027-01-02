package de.tum.cit.aet.hephaestus.reviews.history;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.review.spi.PracticeReviewVolumeQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.triggers.schedule.ReviewBatchCostEstimator;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The review count and the cost that an admin sees before starting reviews leave practice trials out. */
class ReviewEstimatesIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    PracticeReviewVolumeQuery volume;

    @Autowired
    ReviewBatchCostEstimator costs;

    @Autowired
    @FixtureSql.Rows
    JdbcClient jdbc;

    ReviewIntegrationData.Scenario scenario;

    @BeforeEach
    void setup() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

    @Override
    public long serviceWorkspaceId() {
        return scenario.workspace().getId();
    }

    @Test
    void shouldCountEveryReviewButTrialsInTheRecentVolume() {
        var since = Instant.now().minus(Duration.ofDays(30));
        review(ReviewOrigin.EVENT);
        review(ReviewOrigin.REQUEST);
        review(ReviewOrigin.TRIAL);

        assertThat(volume.countSince(scenario.workspace().getId(), since)).isEqualTo(2);
    }

    @Test
    void shouldLeaveTrialsOutOfTheOverviewAndTimingWindow(
            @Autowired ReviewOverviewRepository overview, @Autowired ReviewTimingRepository timing) {
        long workspace = scenario.workspace().getId();
        var from = Instant.now().minus(Duration.ofDays(1));
        var to = Instant.now().plus(Duration.ofDays(1));
        overview = fixtureSql.asWorkspaceCaller(overview);
        completed(ReviewOrigin.TRIAL, "8.00");
        assertThat(overview.first(workspace)).isEmpty();
        var live = completed(ReviewOrigin.EVENT, "0.40");
        review(ReviewOrigin.TRIAL);

        assertThat(overview.statuses(workspace, from, to))
                .extracting(ReviewOverviewRepository.StatusCount::getCount)
                .containsExactly(1);
        assertThat(overview.buckets(
                        workspace, from, to, new Long[] {from.getEpochSecond()}, new UUID[0], new Integer[0]))
                .extracting(ReviewOverviewRepository.BucketCount::getReviews)
                .containsExactly(1);
        assertThat(timing.window(workspace, from, new UUID(0, 0), to))
                .extracting(ReviewTimingRepository.CursorRow::getId)
                .containsExactly(live);
    }

    @Test
    void shouldEstimateFromReviewsOfTheSameKindWithoutTrials() {
        completed(ReviewOrigin.EVENT, "0.40");
        completed(ReviewOrigin.REQUEST, "0.60");
        completed(ReviewOrigin.TRIAL, "8.00");

        assertThat(costs.estimateTotalUsd(
                        scenario.workspace().getId(), scenario.item().getKind().value(), 10))
                .isEqualByComparingTo("5.00");
        assertThat(costs.estimateTotalUsd(scenario.workspace().getId(), "github.issue", 10))
                .isNull();
    }

    @Test
    void shouldShowTheCostOfATrialButLeaveItOutOfTheEstimate(@Autowired ReviewRuntimeQuery runtime) {
        var trial = completed(ReviewOrigin.TRIAL, "8.00");
        var usage = runtime.usage(scenario.workspace().getId(), trial);
        assertThat(usage.calls()).isOne();
        assertThat(usage.costUsd()).isEqualByComparingTo("8.00");

        assertThat(costs.estimateTotalUsd(
                        scenario.workspace().getId(), scenario.item().getKind().value(), 10))
                .isNull();
    }

    @Test
    void shouldEstimateNoCostWhenACallOfAReviewHasNoKnownCost() {
        completed(ReviewOrigin.EVENT, "0.40");
        completed(ReviewOrigin.EVENT, null);

        assertThat(costs.estimateTotalUsd(
                        scenario.workspace().getId(), scenario.item().getKind().value(), 10))
                .isNull();
    }

    private ReviewAdmissionData.Pending review(ReviewOrigin origin) {
        return admissions.pending(scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), origin);
    }

    /** A completed review whose only model call cost this much, or null for a call without a price and an upper bound. */
    private UUID completed(ReviewOrigin origin, @Nullable String costUsd) {
        var pending = review(origin);
        jdbc.sql("UPDATE review SET status = 'COMPLETE', completed_at = now() WHERE id = :id")
                .param("id", pending.review().getId())
                .update();
        jdbc.sql("""
                INSERT INTO llm_usage_event (id, workspace_id, call_state, job_type, source_type, source_id,
                    source_attempt, review_id, model_kind, runtime_call, pricing_state, funding_source, cost_usd,
                    usage_provenance, measurement_verification, started_at, occurred_at)
                SELECT gen_random_uuid(), r.workspace_id, 'ENDED', 'RUNTIME_REVIEW', 'REVIEW_JOB', gen_random_uuid(),
                    1, r.id, 'CHAT', 'first', :pricing, 'INSTANCE', CAST(:cost AS numeric), 'PROXY', 'VERIFIED',
                    now(), now()
                FROM review r WHERE r.id = :review
                """)
                .param("pricing", costUsd == null ? "UNPRICED" : "PRICED")
                .param("cost", costUsd == null ? null : new BigDecimal(costUsd))
                .param("review", pending.review().getId())
                .update();
        return pending.review().getId();
    }
}
