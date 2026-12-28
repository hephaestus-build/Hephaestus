package de.tum.cit.aet.hephaestus.reviews.review.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOverviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTimingRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeReviewVolumeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The review count and the cost that an admin sees before starting reviews leave practice trials out. */
class ReviewEstimatesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    PracticeReviewVolumeQuery volume;

    @Autowired
    ReviewBatchCostEstimator costs;

    @Autowired
    JdbcClient jdbc;

    ReviewIntegrationData.Scenario scenario;

    @BeforeEach
    void setup() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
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
    void shouldCountOnlyTheReadersTrialsInReviewFiguresAndExcludeThemFromTiming(
            @Autowired ReviewOverviewRepository overview, @Autowired ReviewTimingRepository timing) {
        long workspace = scenario.workspace().getId();
        var from = Instant.now().minus(Duration.ofDays(1));
        var to = Instant.now().plus(Duration.ofDays(1));
        long requester = Objects.requireNonNull(scenario.account().getId());
        long otherReader = Long.MAX_VALUE;
        completed(ReviewOrigin.TRIAL, "8.00");
        assertThat(overview.first(workspace, otherReader, "{}")).isEmpty();
        assertThat(overview.first(workspace, requester, "{}")).isPresent();
        var live = completed(ReviewOrigin.EVENT, "0.40");
        review(ReviewOrigin.TRIAL);

        assertThat(overview.statuses(workspace, otherReader, from, to, "{}"))
                .extracting(ReviewOverviewRepository.StatusCount::getCount)
                .containsExactly(1);
        assertThat(
                        overview
                                .buckets(
                                        workspace,
                                        otherReader,
                                        from,
                                        to,
                                        new Long[] {from.getEpochSecond()},
                                        "{}",
                                        "{}")
                                .stream()
                                .filter(row -> row.getKind().equals("REVIEW"))
                                .mapToInt(ReviewOverviewRepository.BucketCount::getAmount)
                                .sum())
                .isEqualTo(1);
        assertThat(
                        overview
                                .buckets(workspace, requester, from, to, new Long[] {from.getEpochSecond()}, "{}", "{}")
                                .stream()
                                .filter(row -> row.getKind().equals("REVIEW"))
                                .mapToInt(ReviewOverviewRepository.BucketCount::getAmount)
                                .sum())
                .isEqualTo(3);
        assertThat(timing.window(workspace, from, to, "{}", null, null))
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
        assertThat(costs.estimateTotalUsd(scenario.workspace().getId(), "scm.issue", 10))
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
                INSERT INTO llm_usage_event (id, workspace_id, run_id, lease_epoch, call_state, job_type, source_type,
                    source_id, source_attempt, review_id, model_kind, pricing_state, funding_source, cost_usd,
                    usage_provenance, measurement_verification, started_at, occurred_at)
                SELECT gen_random_uuid(), j.workspace_id, j.run_id, r.lease_epoch, 'ENDED', 'PRACTICE_REVIEW',
                    'REVIEW_JOB', j.id, 0, j.review_id, 'CHAT', :pricing, 'INSTANCE', CAST(:cost AS numeric), 'PROXY', 'VERIFIED',
                    now(), now()
                FROM review_job j JOIN agent_run r ON r.id = j.run_id WHERE j.id = :job
                """)
                .param("pricing", costUsd == null ? "UNPRICED" : "PRICED")
                .param("cost", costUsd == null ? null : new BigDecimal(costUsd))
                .param("job", pending.jobId())
                .update();
        return pending.review().getId();
    }
}
