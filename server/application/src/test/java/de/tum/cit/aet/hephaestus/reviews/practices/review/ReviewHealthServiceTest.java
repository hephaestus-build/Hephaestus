package de.tum.cit.aet.hephaestus.reviews.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.time.TimeRange;
import de.tum.cit.aet.hephaestus.practices.PracticeService;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeGroup;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewHealthDTO.Code;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewHealthDTO.DeliveryEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewHealthDTO.DispatchHoldEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewHealthDTO.FeedbackModeEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewHealthDTO.Problem;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewHealthDTO.QueueBudgetEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewHealthDTO.QueueStallEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewHealthDTO.ScopeEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewHealthDTO.Severity;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewTimingDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.review.dto.ReviewTimingStageDTO;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewDispatchHolds;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewHoldReason;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewQueueSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.practices.review.PracticeReviewScopeSummaryDTO;
import de.tum.cit.aet.hephaestus.workspaces.practices.review.PracticeReviewSettingsDTO;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.settings.PracticeDeliveryStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.test.util.ReflectionTestUtils;

class ReviewHealthServiceTest extends BaseUnitTest {
    private static final long WORKSPACE = 17L;
    private static final long READER = 23L;
    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");
    private static final WorkspaceContext CONTEXT =
            new WorkspaceContext(WORKSPACE, "test", "Test", null, null, Set.of());

    private final ReviewQueueService queue = mock(ReviewQueueService.class);
    private final ReviewTimingService timing = mock(ReviewTimingService.class);
    private final PracticeReviewSettingsService settings = mock(PracticeReviewSettingsService.class);
    private final PracticeService practices = mock(PracticeService.class);
    private final DefaultListableBeanFactory dispatch = new DefaultListableBeanFactory();
    private final ReviewHealthService health = new ReviewHealthService(
            queue, timing, settings, practices, dispatch.getBeanProvider(ReviewDispatchHolds.class));

    @BeforeEach
    void startWithoutProblems() {
        queue(0, null, 0, 0);
        settings(PracticeDeliveryStatus.ACTIVE, 1, 2, FeedbackMode.AUTOMATIC);
        when(practices.listPractices(CONTEXT, null)).thenReturn(List.of());
    }

    @Test
    void shouldReportAStallOnlyAboveBothWaitThresholdsWithNoRecentCompletion() {
        p90(2400.5);
        queue(2, NOW.minusMillis(2_400_500), 0, 0);
        assertThat(health.health(CONTEXT, READER)).isEmpty();

        queue(2, NOW.minusMillis(2_400_501), 0, 0);
        assertThat(health.health(CONTEXT, READER))
                .containsExactly(new Problem(
                        Code.QUEUE_STALLED,
                        Severity.CRITICAL,
                        new QueueStallEvidenceDTO(2, 2400.501, 0, 2400.5, null),
                        "get_review_queue"));

        queue(2, NOW.minusSeconds(2500), 0, 1);
        assertThat(health.health(CONTEXT, READER)).isEmpty();
        queue(0, null, 0, 0);
        assertThat(health.health(CONTEXT, READER)).isEmpty();
    }

    @Test
    void shouldReportAStallWithCountsOnlyWhenEveryWaitingReviewIsHidden() {
        p90(null);
        queue(4, NOW.minusSeconds(3600), null, 0, 0);

        assertThat(health.health(CONTEXT, READER))
                .containsExactly(new Problem(
                        Code.QUEUE_STALLED,
                        Severity.CRITICAL,
                        new QueueStallEvidenceDTO(4, null, 0, null, null),
                        "get_review_queue"));
    }

    @Test
    void shouldNameTheOldestWaitOnlyAmongReadableReviewsWhenAHiddenReviewWaitsLonger() {
        p90(null);
        queue(4, NOW.minusSeconds(7200), NOW.minusSeconds(2000), 0, 0);

        assertThat(health.health(CONTEXT, READER))
                .containsExactly(new Problem(
                        Code.QUEUE_STALLED,
                        Severity.CRITICAL,
                        new QueueStallEvidenceDTO(4, 2000.0, 0, null, null),
                        "get_review_queue"));
    }

    @Test
    void shouldUseOnlyTheThirtyMinuteThresholdWhenP90IsMissing() {
        p90(null);
        queue(1, NOW.minusSeconds(1800), 0, 0);
        assertThat(health.health(CONTEXT, READER)).isEmpty();

        queue(1, NOW.minusSeconds(1801), 0, 0);
        assertThat(health.health(CONTEXT, READER))
                .containsExactly(new Problem(
                        Code.QUEUE_STALLED,
                        Severity.CRITICAL,
                        new QueueStallEvidenceDTO(1, 1801.0, 0, null, null),
                        "get_review_queue"));
    }

    @Test
    void shouldIncludeDispatchEvidenceWhenTheProviderIsPresent() {
        var holds = mock(ReviewDispatchHolds.class);
        dispatch.registerSingleton("reviewDispatchHolds", holds);
        when(holds.heldByReason(WORKSPACE)).thenReturn(Map.of(ReviewHoldReason.FULL, 2L));
        p90(null);
        queue(3, NOW.minusSeconds(2000), 0, 0);

        assertThat(health.health(CONTEXT, READER))
                .containsExactly(new Problem(
                        Code.QUEUE_STALLED,
                        Severity.CRITICAL,
                        new QueueStallEvidenceDTO(3, 2000.0, 0, null, new DispatchHoldEvidenceDTO(0, 0, 2, 0, 0)),
                        "get_review_queue"));
    }

    @Test
    void shouldReportBudgetOnlyWhileReviewsAreHeld() {
        assertThat(health.health(CONTEXT, READER)).isEmpty();
        queue(0, null, 3, 0);

        assertThat(health.health(CONTEXT, READER))
                .containsExactly(new Problem(
                        Code.QUEUE_HELD_FOR_BUDGET,
                        Severity.WARNING,
                        new QueueBudgetEvidenceDTO(3),
                        "get_review_queue"));
    }

    @Test
    void shouldReportDeliveryOnlyWhilePaused() {
        assertThat(health.health(CONTEXT, READER)).isEmpty();
        settings(PracticeDeliveryStatus.PAUSED, 1, 2, FeedbackMode.AUTOMATIC);

        assertThat(health.health(CONTEXT, READER))
                .containsExactly(new Problem(
                        Code.DELIVERY_PAUSED,
                        Severity.WARNING,
                        new DeliveryEvidenceDTO(PracticeDeliveryStatus.PAUSED),
                        "get_review_settings"));
    }

    @Test
    void shouldReportFeedbackOffOnlyWhenAtLeastOnePracticeIsInUseAndAllEffectiveModesAreOff() {
        assertThat(health.health(CONTEXT, READER)).isEmpty();

        var draft = new Practice();
        ReflectionTestUtils.setField(draft, "state", PracticeState.DRAFT);
        var inherited = new Practice();
        var group = new PracticeGroup();
        group.setFeedbackMode(FeedbackMode.OFF);
        inherited.setGroup(group);
        var workspaceDefault = new Practice();
        var explicit = new Practice();
        explicit.setFeedbackMode(FeedbackMode.OFF);
        when(practices.listPractices(CONTEXT, null)).thenReturn(List.of(draft, inherited, explicit, workspaceDefault));
        settings(PracticeDeliveryStatus.ACTIVE, 1, 2, FeedbackMode.OFF);

        assertThat(health.health(CONTEXT, READER))
                .containsExactly(new Problem(
                        Code.FEEDBACK_OFF, Severity.WARNING, new FeedbackModeEvidenceDTO(3, 3), "list_practices"));

        group.setFeedbackMode(FeedbackMode.AUTOMATIC);
        assertThat(health.health(CONTEXT, READER)).isEmpty();
        group.setFeedbackMode(FeedbackMode.OFF);
        settings(PracticeDeliveryStatus.ACTIVE, 1, 2, FeedbackMode.AUTOMATIC);
        assertThat(health.health(CONTEXT, READER)).isEmpty();

        settings(PracticeDeliveryStatus.ACTIVE, 1, 2, FeedbackMode.OFF);
        explicit.setFeedbackMode(FeedbackMode.AUTOMATIC);
        assertThat(health.health(CONTEXT, READER)).isEmpty();
    }

    @Test
    void shouldReportNothingInScopeWhenEitherSelectionIsEmpty() {
        assertThat(health.health(CONTEXT, READER)).isEmpty();
        settings(PracticeDeliveryStatus.ACTIVE, 0, 2, FeedbackMode.AUTOMATIC);
        assertThat(health.health(CONTEXT, READER))
                .containsExactly(new Problem(
                        Code.NOTHING_IN_SCOPE, Severity.WARNING, new ScopeEvidenceDTO(0, 2), "get_review_settings"));

        settings(PracticeDeliveryStatus.ACTIVE, 1, 0, FeedbackMode.AUTOMATIC);
        assertThat(health.health(CONTEXT, READER))
                .containsExactly(new Problem(
                        Code.NOTHING_IN_SCOPE, Severity.WARNING, new ScopeEvidenceDTO(1, 0), "get_review_settings"));
    }

    @Test
    void shouldNotReportNothingInScopeWhenThereIsNothingToSelect() {
        assertThat(health.health(CONTEXT, READER)).isEmpty();
        settings(
                PracticeDeliveryStatus.ACTIVE,
                new PracticeReviewScopeSummaryDTO(0, 0, 0, 0, 0, 7),
                FeedbackMode.AUTOMATIC);

        assertThat(health.health(CONTEXT, READER)).isEmpty();
    }

    private void queue(long waiting, @Nullable Instant oldest, long budget, long finished) {
        queue(waiting, oldest, oldest, budget, finished);
    }

    /** {@code oldest} is the oldest wait among all reviews, {@code readableOldest} among those the reader may read. */
    private void queue(
            long waiting, @Nullable Instant oldest, @Nullable Instant readableOldest, long budget, long finished) {
        var all = new ReviewQueueSnapshot(NOW, 0, waiting, oldest, budget, List.of(), finished, finished);
        when(queue.totals(WORKSPACE, READER)).thenReturn(new ReviewQueueTotals(all, readableOldest));
    }

    private void p90(@Nullable Double value) {
        var window = new TimeRange(NOW.minus(Duration.ofDays(7)), NOW);
        var queueStage = new ReviewTimingStageDTO(0L, null, value);
        when(timing.timing(WORKSPACE, window))
                .thenReturn(new ReviewTimingDTO(
                        window.from(),
                        window.to(),
                        queueStage,
                        queueStage,
                        queueStage,
                        queueStage,
                        queueStage,
                        queueStage,
                        null,
                        null,
                        queueStage,
                        null,
                        null,
                        queueStage,
                        0,
                        0L,
                        0L,
                        0L));
    }

    private void settings(PracticeDeliveryStatus status, int repositories, int people, FeedbackMode mode) {
        settings(status, new PracticeReviewScopeSummaryDTO(repositories, 1, people, 2, 0, 7), mode);
    }

    private void settings(PracticeDeliveryStatus status, PracticeReviewScopeSummaryDTO scope, FeedbackMode mode) {
        var config = mock(PracticeReviewSettingsDTO.class);
        when(config.deliveryStatus()).thenReturn(status);
        when(config.scopeSummary()).thenReturn(scope);
        // Read only when a practice is in use; tests without one leave it unread.
        lenient().when(config.defaultFeedbackMode()).thenReturn(mode);
        when(settings.getSettings(CONTEXT)).thenReturn(config);
    }
}
