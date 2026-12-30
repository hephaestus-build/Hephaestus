package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFacts;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunState;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ReviewCallUsage;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.reviews.runtime.RunStatistics;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewTimingFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewUsageAttempt;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class ReviewUsageBulkReadTest extends BaseUnitTest {
    private static final long WORKSPACE = 7;
    private final ReviewRuntimeRepository runtime = mock(ReviewRuntimeRepository.class);
    private final AgentRuns runs = mock(AgentRuns.class);
    private final RunModelUsage modelUsage = mock(RunModelUsage.class);
    private final ReviewRuntimeQueryAdapter adapter = new ReviewRuntimeQueryAdapter(
            mock(RunStatistics.class),
            mock(ReviewJobRepository.class),
            runtime,
            runs,
            modelUsage,
            mock(ReviewTimingFactsQuery.class));

    @Test
    void shouldKeepEveryAttemptAndUnknownPricingWithoutCountingReasoningTwice() {
        var review = UUID.randomUUID();
        var noChargeReview = UUID.randomUUID();
        var ids = Set.of(review, noChargeReview);
        var source = UUID.randomUUID();
        var attempts = List.of(
                attempt(source, 0, 2, 100, 40, 30, new BigDecimal("0.25"), UsagePricingState.PRICED),
                attempt(source, 1, 3, 200, 50, 40, null, UsagePricingState.UNPRICED));
        var noCharge =
                List.of(attempt(UUID.randomUUID(), 0, 1, 10, 6, 2, BigDecimal.ZERO, UsagePricingState.NO_CHARGE));
        when(modelUsage.reviewUsage(WORKSPACE, ids))
                .thenReturn(Stream.concat(called(review, attempts), called(noChargeReview, noCharge))
                        .toList());

        var result = adapter.usageByReview(WORKSPACE, ids);

        var measured = Objects.requireNonNull(result.get(review));
        assertThat(measured.calls()).isEqualTo(5);
        assertThat(measured.inputTokens()).isEqualTo(300);
        assertThat(measured.outputTokens()).isEqualTo(90);
        assertThat(measured.priced()).isFalse();
        assertThat(measured.costUsd()).isNull();
        assertThat(measured.attempts()).containsExactlyElementsOf(attempts);
        var free = Objects.requireNonNull(result.get(noChargeReview));
        assertThat(free.priced()).isTrue();
        assertThat(free.costUsd()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(free.calls()).isOne();
    }

    @Test
    void shouldUseTheSameWholeReviewTotalsForScalarAndBulkReads() {
        var review = UUID.randomUUID();
        var source = UUID.randomUUID();
        var attempts = List.of(
                attempt(source, 0, 1, 10, 8, 4, new BigDecimal("0.25"), UsagePricingState.PRICED),
                attempt(source, 1, 2, 20, 9, 5, new BigDecimal("0.75"), UsagePricingState.PRICED));
        when(modelUsage.reviewUsage(WORKSPACE, Set.of(review)))
                .thenReturn(called(review, attempts).toList());

        var scalar = adapter.usage(WORKSPACE, review);
        var bulk = adapter.usageByReview(WORKSPACE, Set.of(review));

        assertThat(bulk).containsEntry(review, scalar);
        assertThat(scalar.costUsd()).isEqualByComparingTo("1.00");
        assertThat(scalar.calls()).isEqualTo(3);
        assertThat(scalar.outputTokens()).isEqualTo(17);
    }

    @Test
    void shouldLeaveUnmeasuredReviewsAbsentWithoutChangingTheExistingScalarEmptyResult() {
        var review = UUID.randomUUID();
        when(modelUsage.reviewUsage(WORKSPACE, Set.of(review))).thenReturn(List.of());

        assertThat(adapter.usageByReview(WORKSPACE, Set.of(review))).isEmpty();
        var scalar = adapter.usage(WORKSPACE, review);
        assertThat(scalar.calls()).isZero();
        assertThat(scalar.costUsd()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(scalar.priced()).isTrue();
        assertThat(scalar.attempts()).isEmpty();
    }

    @Test
    void shouldNotReadTheLedgerWhenNoReviewsWereRequested() {
        assertThat(adapter.usageByReview(WORKSPACE, Set.of())).isEmpty();
        verifyNoInteractions(runtime, modelUsage);
    }

    @Test
    void shouldListAClaimWithoutCallsInTheDatabasesOrderOfJobsAndAttempts() {
        var review = UUID.randomUUID();
        var early = UUID.fromString("10000000-0000-0000-0000-000000000000");
        // Java compares the halves of a UUID as signed numbers, so it puts this one first.
        var late = UUID.fromString("80000000-0000-0000-0000-000000000000");
        var first = attempt(late, 0, 1, 10, 5, 0, BigDecimal.ONE, UsagePricingState.PRICED);
        var other = attempt(early, 2, 1, 10, 5, 0, BigDecimal.ONE, UsagePricingState.PRICED);
        when(modelUsage.reviewUsage(WORKSPACE, Set.of(review)))
                .thenReturn(called(review, List.of(other, first)).toList());
        var runId = UUID.randomUUID();
        when(runtime.currentRuns(eq(WORKSPACE), any()))
                .thenReturn(List.of(new ReviewRuntimeRepository.RunOfJob(review, late, runId)));
        when(runs.facts(WORKSPACE, List.of(runId)))
                .thenReturn(Map.of(
                        runId,
                        new AgentRunFacts(
                                runId,
                                AgentRunKind.REVIEW,
                                AgentRunBand.BATCH,
                                "review:" + review,
                                AgentRunState.LEASED,
                                ReviewRunKind.epoch(1),
                                1,
                                Instant.EPOCH,
                                null,
                                null,
                                Instant.EPOCH,
                                Instant.EPOCH)));

        assertThat(adapter.usage(WORKSPACE, review).attempts())
                .containsExactly(
                        other,
                        first,
                        attempt(late, 1, 0, 0, 0, 0, new BigDecimal("0.000000"), UsagePricingState.NO_CHARGE));
    }

    private static Stream<ReviewCallUsage> called(UUID review, List<ReviewUsageAttempt> attempts) {
        return attempts.stream()
                .map(attempt -> new ReviewCallUsage(
                        review,
                        attempt.jobId(),
                        attempt.attempt(),
                        attempt.calls(),
                        attempt.inputTokens(),
                        attempt.outputTokens(),
                        attempt.reasoningTokens(),
                        attempt.cacheReadTokens(),
                        attempt.cacheWriteTokens(),
                        attempt.costUsd(),
                        attempt.pricingState(),
                        attempt.includesUpperBound()));
    }

    private static ReviewUsageAttempt attempt(
            UUID source,
            int index,
            long calls,
            long input,
            long output,
            long reasoning,
            @Nullable BigDecimal cost,
            UsagePricingState pricing) {
        return new ReviewUsageAttempt(source, index, calls, input, output, reasoning, 0, 0, cost, pricing, false);
    }
}
