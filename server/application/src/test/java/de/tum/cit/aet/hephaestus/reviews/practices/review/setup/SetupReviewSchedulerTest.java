package de.tum.cit.aet.hephaestus.reviews.practices.review.setup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.integration.core.framework.ScanScopesFixtures;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.practices.review.schedule.ReviewBatchProperties;
import de.tum.cit.aet.hephaestus.reviews.practices.review.schedule.ReviewBatchScopeQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.review.schedule.ReviewBatchSpend;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewedItem;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.SetupReviewRequest;
import de.tum.cit.aet.hephaestus.workspaces.practices.review.setup.ReviewSetupRepository;
import de.tum.cit.aet.hephaestus.workspaces.practices.review.setup.ReviewSetupRepository.ScheduledSetup;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.ReviewCadence;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The scheduler's own rules: when a setup is due, which key it names, how its reviews share a budget, and a refusal. */
@Tag("unit")
class SetupReviewSchedulerTest {
    private static final long WS = 7;
    private static final Instant CREATED = Instant.parse("2026-12-01T06:00:00.123456Z");
    private static final Instant DUE = CREATED.plus(Duration.ofDays(1));
    private static final BigDecimal BUDGET = new BigDecimal("10.0000");

    private final ReviewSetupRepository setups = mock(ReviewSetupRepository.class);
    private final SetupReviewRequests requests = mock(SetupReviewRequests.class);
    private final ReviewRepository reviews = mock(ReviewRepository.class);
    private final ReviewBatchScopeQuery scope = mock(ReviewBatchScopeQuery.class);
    private final ReviewBatchSpend spend = mock(ReviewBatchSpend.class);
    private final SetupReviewScheduler scheduler = new SetupReviewScheduler(
            setups,
            requests,
            reviews,
            scope,
            spend,
            new ReviewBatchProperties(25, Duration.ofDays(400), 5000, Duration.ofDays(90)),
            new Clock() {
                @Override
                public ZoneId getZone() {
                    return ZoneOffset.UTC;
                }

                @Override
                public Clock withZone(ZoneId zone) {
                    return this;
                }

                @Override
                public Instant instant() {
                    return clockAt;
                }
            },
            ScanScopesFixtures.repositories());

    /** What the scheduler's clock reads: a request may move it on. */
    private Instant clockAt = Instant.parse("2026-12-02T06:01:00Z");

    private final UUID setup = UUID.randomUUID();

    /** The reviews that each key started, and what each one spent: the whole cap it was given. */
    private final Map<UUID, UUID> started = new HashMap<>();

    private final Map<UUID, BigDecimal> spent = new HashMap<>();

    private record Keyed(UUID getRequestKey, UUID getId) implements ReviewRepository.KeyedReview {}

    @BeforeEach
    void setUp() {
        when(setups.findScheduled(any()))
                .thenReturn(
                        List.of(new ScheduledSetup(setup, WS, "scm.repository", ReviewCadence.DAILY, CREATED, BUDGET)));
        when(scope.select(anyLong(), eq("scm.repository"), any(), any(), anyInt()))
                .thenReturn(List.of(11L, 12L, 13L));
        when(reviews.findScheduledIdsSince(anyLong(), any(), any())).thenAnswer(call -> Set.copyOf(started.values()));
        when(reviews.findByRequestKeys(anyLong(), anyCollection())).thenAnswer(call -> {
            Collection<UUID> keys = call.getArgument(1);
            return started.entrySet().stream()
                    .filter(entry -> keys.contains(entry.getKey()))
                    .map(entry -> (ReviewRepository.KeyedReview) new Keyed(entry.getKey(), entry.getValue()))
                    .toList();
        });
        when(spend.remaining(anyLong(), eq(BUDGET), anySet())).thenAnswer(call -> {
            Set<UUID> ids = call.getArgument(2);
            var used = spent.entrySet().stream()
                    .filter(entry -> ids.contains(entry.getKey()))
                    .map(Map.Entry::getValue)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            return new ReviewBatchSpend.Snapshot(BUDGET.subtract(used).max(BigDecimal.ZERO), true);
        });
    }

    @Test
    void shouldBeDueOneIntervalAfterCreationAndThenAtTheLatestDueTimeOnly() {
        assertThat(SetupReviewScheduler.dueAt(CREATED, ReviewCadence.DAILY, CREATED.plusSeconds(23 * 3600)))
                .isEmpty();
        assertThat(SetupReviewScheduler.dueAt(CREATED, ReviewCadence.DAILY, CREATED.plus(Duration.ofDays(1))))
                .contains(CREATED.plus(Duration.ofDays(1)));
        assertThat(SetupReviewScheduler.dueAt(CREATED, ReviewCadence.DAILY, CREATED.plus(Duration.ofHours(8 * 24 + 5))))
                .as("after a pause only the latest due time runs")
                .contains(CREATED.plus(Duration.ofDays(8)));
        assertThat(SetupReviewScheduler.dueAt(CREATED, ReviewCadence.WEEKLY, CREATED.plus(Duration.ofDays(15))))
                .contains(CREATED.plus(Duration.ofDays(14)));
        var nanos = Instant.parse("2026-12-01T06:00:00.123456789Z");
        assertThat(SetupReviewScheduler.dueAt(nanos, ReviewCadence.DAILY, nanos.plus(Duration.ofDays(1))))
                .as("truncated to what PostgreSQL stores")
                .contains(Instant.parse("2026-12-02T06:00:00.123456Z"));
    }

    @Test
    void shouldAskAgainWithTheSameKeyAfterAScanWasActive() {
        var now = CREATED.plus(Duration.ofDays(1)).plusSeconds(60);
        when(requests.request(any(), any())).thenThrow(scanActive()).thenAnswer(call -> start(call.getArgument(0)));

        scheduler.run(now);
        scheduler.run(now);

        var asked = ArgumentCaptor.forClass(SetupReviewRequest.class);
        verify(requests, times(2)).request(asked.capture(), any());
        var key = SetupReviewRequest.scheduleKey(setup, CREATED.plus(Duration.ofDays(1)), 11L);
        assertThat(asked.getAllValues())
                .extracting(SetupReviewRequest::requestKey)
                .containsExactly(key, key);
        assertThat(started).containsOnlyKeys(key);
    }

    @Test
    void shouldShareOneBudgetAmongTheRepositoriesOfOneDueTime() {
        var now = CREATED.plus(Duration.ofDays(1)).plusSeconds(60);
        List<@Nullable BigDecimal> caps = new ArrayList<>();
        when(requests.request(any(), any())).thenAnswer(call -> {
            BigDecimal cap = call.getArgument(1);
            caps.add(cap);
            var review = start(call.getArgument(0));
            // The first review spends 7 of the 10, the second whatever is left.
            spent.put(review, caps.size() == 1 ? new BigDecimal("7") : cap);
            return review;
        });

        for (int tick = 0; tick < 4; tick++) scheduler.run(now);

        assertThat(caps).containsExactly(BUDGET, new BigDecimal("3.0000"));
        assertThat(spent.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add))
                .as("three repositories at one due time spend no more than the setup's budget")
                .isLessThanOrEqualTo(BUDGET);
        assertThat(started).hasSize(2);
    }

    @Test
    void shouldGoOnToTheNextRepositoryWhenOneIsIneligible() {
        when(requests.request(any(), any()))
                .thenThrow(new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.SETUP_NOT_REPOSITORY))
                .thenAnswer(call -> start(call.getArgument(0)));

        scheduler.run(DUE.plusSeconds(60));

        assertThat(askedRepositories(2)).containsExactly(11L, 12L);
    }

    @Test
    void shouldGoOnToTheNextRepositoryWhenTheRequestForOneFails() {
        when(requests.request(any(), any()))
                .thenThrow(new IllegalStateException("The repository has no default branch."))
                .thenAnswer(call -> start(call.getArgument(0)));

        scheduler.run(DUE.plusSeconds(60));

        assertThat(askedRepositories(2)).containsExactly(11L, 12L);
    }

    @Test
    void shouldAskNoOtherRepositoryWhenTheSetupIsRefused() {
        when(requests.request(any(), any()))
                .thenThrow(new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.SETUP_UNSUPPORTED, ReviewRefusal.SETUP_WITHOUT_BUDGET));

        scheduler.run(DUE.plusSeconds(60));

        assertThat(askedRepositories(1)).containsExactly(11L);
    }

    @Test
    void shouldEndOneWorkspacesTurnWhenAScanIsActiveAndGoOnWithAnotherWorkspace() {
        UUID later = UUID.randomUUID();
        UUID elsewhere = UUID.randomUUID();
        when(setups.findScheduled(any()))
                .thenReturn(List.of(
                        new ScheduledSetup(setup, WS, "scm.repository", ReviewCadence.DAILY, CREATED, BUDGET),
                        new ScheduledSetup(later, WS, "scm.repository", ReviewCadence.DAILY, CREATED, BUDGET),
                        new ScheduledSetup(elsewhere, WS + 1, "scm.repository", ReviewCadence.DAILY, CREATED, BUDGET)));
        when(requests.request(any(), any())).thenThrow(scanActive()).thenAnswer(call -> start(call.getArgument(0)));

        scheduler.run(DUE.plusSeconds(60));

        var asked = ArgumentCaptor.forClass(SetupReviewRequest.class);
        verify(requests, times(2)).request(asked.capture(), any());
        assertThat(asked.getAllValues()).extracting(SetupReviewRequest::setupId).containsExactly(setup, elsewhere);
    }

    @Test
    void shouldScheduleNoReviewWhenTheReviewScopeIsLargerThanABatchMayBe() {
        when(scope.select(anyLong(), eq("scm.repository"), any(), any(), anyInt()))
                .thenReturn(LongStream.rangeClosed(1, 5001).boxed().toList());

        scheduler.run(DUE.plusSeconds(60));

        verify(requests, never()).request(any(), any());
    }

    @Test
    void shouldStopBetweenRepositoriesOnceTheTickHasUsedItsTime() {
        when(requests.request(any(), any())).thenAnswer(call -> {
            clockAt = clockAt.plus(Duration.ofMinutes(6));
            throw new IllegalStateException("The mirror fetch timed out.");
        });

        scheduler.run(DUE.plusSeconds(60));

        assertThat(askedRepositories(1)).containsExactly(11L);
    }

    @Test
    void shouldAskNothingForADueTimeThatIsDone() {
        for (long repository : List.of(11L, 12L, 13L))
            started.put(SetupReviewRequest.scheduleKey(setup, DUE, repository), UUID.randomUUID());

        scheduler.run(DUE.plusSeconds(60));

        verify(requests, never()).request(any(), any());
    }

    @Test
    void shouldWaitWhileAnAttemptOfTheDueTimeHasNoPrice() {
        when(spend.remaining(eq(WS), eq(BUDGET), anySet())).thenReturn(new ReviewBatchSpend.Snapshot(null, false));

        scheduler.run(DUE.plusSeconds(60));

        verify(requests, never()).request(any(), any());
    }

    @Test
    void shouldAskNothingWhileAScanIsUnderWayOrBeforeTheFirstDueTime() {
        when(reviews.existsByWorkspaceIdAndKindAndStatusIn(anyLong(), any(), any()))
                .thenReturn(true);
        scheduler.run(CREATED.plus(Duration.ofDays(1)).plusSeconds(60));
        when(reviews.existsByWorkspaceIdAndKindAndStatusIn(anyLong(), any(), any()))
                .thenReturn(false);
        scheduler.run(CREATED.plusSeconds(60));

        verify(requests, never()).request(any(), any());
    }

    private List<Long> askedRepositories(int count) {
        var asked = ArgumentCaptor.forClass(SetupReviewRequest.class);
        verify(requests, times(count)).request(asked.capture(), any());
        return asked.getAllValues().stream()
                .map(request -> ((ReviewedItem.RepositoryCommit) request.item()).repositoryItemId())
                .toList();
    }

    private UUID start(SetupReviewRequest request) {
        var review = UUID.randomUUID();
        started.put(request.requestKey(), review);
        return review;
    }

    private static ReviewRequestRejected scanActive() {
        return new ReviewRequestRejected(ReviewRequestRejected.Reason.SCAN_ACTIVE, "A scan is already active.");
    }
}
