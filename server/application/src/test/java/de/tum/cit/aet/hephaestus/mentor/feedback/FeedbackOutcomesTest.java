package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecisionRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class FeedbackOutcomesTest {

    private static final Instant ORDERED = Instant.parse("2026-11-03T10:00:00Z");

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final FeedbackRepository feedback = mock(FeedbackRepository.class);
    private final FeedbackReviews reviews = mock(FeedbackReviews.class);
    private final FeedbackDecisionRepository decisions = mock(FeedbackDecisionRepository.class);
    private final FeedbackOutcomes outcomes = new FeedbackOutcomes(registry, feedback, reviews, decisions);

    @Test
    void shouldObserveTheReviewsFirstDeliveryFromItsOccasionWhenItsFirstCopyIsPosted() {
        var row = row(FeedbackState.UNCONFIRMED, null);
        when(feedback.updateDelivery(anyLong(), any(), any(), any(), any())).thenReturn(1);
        when(reviews.timing(1, row.getReviewId()))
                .thenReturn(Optional.of(new FeedbackReviews.Timing(ReviewOrigin.EVENT, ORDERED)));

        outcomes.update(row, FeedbackState.DELIVERED, null, ORDERED.plus(Duration.ofMinutes(20)));

        assertThat(settled("delivered", "none")).isEqualTo(1);
        Timer delay = registry.get(FeedbackMetrics.REVIEW_FIRST_DELIVERY)
                .tags("trigger", "event", "approval", "none")
                .timer();
        assertThat(delay.count()).isEqualTo(1);
        assertThat(Arrays.stream(delay.takeSnapshot().histogramCounts())
                        .filter(bucket -> bucket.bucket(TimeUnit.MINUTES) == 30)
                        .findFirst()
                        .orElseThrow()
                        .count())
                .as("the delivery falls within the 30-minute objective")
                .isEqualTo(1);
    }

    @Test
    void shouldTimeTheFirstDeliveryByTheReviewOriginAndSkipAReviewThatIsGone() {
        when(feedback.updateDelivery(anyLong(), any(), any(), any(), any())).thenReturn(1);
        var scheduled = row(FeedbackState.UNCONFIRMED, null);
        review(scheduled, ReviewOrigin.SCHEDULE);
        var gone = row(FeedbackState.UNCONFIRMED, null);
        when(reviews.timing(1, gone.getReviewId())).thenReturn(Optional.empty());

        outcomes.update(scheduled, FeedbackState.DELIVERED, null, ORDERED.plus(Duration.ofMinutes(3)));
        outcomes.update(gone, FeedbackState.DELIVERED, null, ORDERED.plus(Duration.ofMinutes(3)));

        assertThat(settled("delivered", "none")).isEqualTo(2);
        assertThat(registry.get(FeedbackMetrics.REVIEW_FIRST_DELIVERY).timers())
                .filteredOn(timer -> timer.count() > 0)
                .singleElement()
                .satisfies(timer -> {
                    assertThat(timer.getId().getTag("trigger")).isEqualTo("schedule");
                    assertThat(timer.totalTime(TimeUnit.MINUTES)).isEqualTo(3);
                });
    }

    @Test
    void shouldCountNothingWhenTheWriteChangedNoRow() {
        var row = row(FeedbackState.READY, null);

        outcomes.update(row, FeedbackState.DELIVERED, null, ORDERED);

        assertThat(settled("delivered", "none")).isZero();
        assertThat(firstDeliveries()).isZero();
    }

    @Test
    void shouldObserveAReviewOnceWhenAnotherOfItsFeedbackWasPostedFirst() {
        var row = row(FeedbackState.UNCONFIRMED, null);
        when(feedback.updateDelivery(anyLong(), any(), any(), any(), any())).thenReturn(1);
        when(feedback.hasOtherPostedFeedback(1, row.getReviewId(), row.getId())).thenReturn(true);
        review(row, ReviewOrigin.EVENT);

        outcomes.update(row, FeedbackState.DELIVERED, null, ORDERED.plusSeconds(60));

        assertThat(settled("delivered", "none")).isEqualTo(1);
        assertThat(firstDeliveries()).isZero();
    }

    @Test
    void shouldLogAMoveToASettledStateOnceAndARepeatedStateNever() {
        when(feedback.updateDelivery(anyLong(), any(), any(), any(), any())).thenReturn(1);
        when(feedback.hasOtherPostedFeedback(anyLong(), any(), any())).thenReturn(true);
        var ready = row(FeedbackState.READY, null);
        var delivered = row(FeedbackState.DELIVERED, ORDERED);

        try (var logs = new LogCapture(FeedbackOutcomes.class)) {
            outcomes.update(ready, FeedbackState.DELIVERED, null, ORDERED);
            assertThat(logs.events("feedback.copy.settled")).singleElement().satisfies(fields -> {
                assertThat(fields).containsEntry("feedback.id", ready.getId().toString());
                assertThat(fields).containsEntry("feedback.state", "delivered");
            });

            outcomes.update(delivered, FeedbackState.DELIVERED, null, ORDERED);
            assertThat(logs.events("feedback.copy.settled")).hasSize(1);
        }
    }

    @Test
    void shouldNotCountAgainAStateAndADeliveryThatTheFeedbackAlreadyHas() {
        var row = row(FeedbackState.DELIVERED, ORDERED);
        when(feedback.updateDelivery(anyLong(), any(), any(), any(), any())).thenReturn(1);
        review(row, ReviewOrigin.EVENT);

        outcomes.update(row, FeedbackState.DELIVERED, null, ORDERED.plusSeconds(60));

        assertThat(settled("delivered", "none")).isZero();
        assertThat(firstDeliveries()).isZero();
    }

    @Test
    void shouldLogSettledFeedbackOnceWithItsDestinationAndReason() {
        var withheld = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .destination(FeedbackDestination.CONVERSATION)
                .state(FeedbackState.WITHHELD)
                .stopReason(FeedbackStopReason.VOLUME_CAPPED)
                .build();

        try (var logs = new LogCapture(FeedbackOutcomes.class)) {
            outcomes.created(withheld);
            outcomes.created(row(FeedbackState.READY, null));

            assertThat(logs.events("feedback.copy.settled")).singleElement().satisfies(fields -> {
                assertThat(fields).containsEntry("feedback.id", withheld.getId().toString());
                assertThat(fields).containsEntry("feedback.destination", "conversation");
                assertThat(fields).containsEntry("feedback.state", "withheld");
                assertThat(fields).containsEntry("feedback.reason", "volume_capped");
            });
        }
    }

    /**
     * A developer's answer counts and logs as one with the other reasons that hold feedback back, as staff read it (ADR
     * 0164, amendment of 2026-12-05): a count or a log line of its own would say, beside the feedback id, that the
     * developer answered.
     */
    @Test
    void shouldCountAndLogAnAnswerAsNotSentAgainLikeTheReasonsThatNeedNoAnswer() {
        var reasons = List.of(
                FeedbackStopReason.REACTED_DISAGREE,
                FeedbackStopReason.REACTED_NOT_APPLICABLE,
                FeedbackStopReason.COMPOSER_WITHHELD);
        try (var logs = new LogCapture(FeedbackOutcomes.class)) {
            for (var reason : reasons) {
                outcomes.created(Feedback.builder()
                        .id(UUID.randomUUID())
                        .workspaceId(1)
                        .reviewId(UUID.randomUUID())
                        .destination(FeedbackDestination.ON_WORK)
                        .state(FeedbackState.WITHHELD)
                        .stopReason(reason)
                        .build());
            }
            assertThat(logs.events("feedback.copy.settled"))
                    .hasSize(3)
                    .allSatisfy(fields -> assertThat(fields).containsEntry("feedback.reason", "not_sent_again"));
        }
        assertThat(settled("withheld", "not_sent_again")).isEqualTo(3);
        assertThat(registry.get(FeedbackMetrics.FEEDBACK_SETTLED).counters())
                .extracting(counter -> counter.getId().getTag("reason"))
                .doesNotContain("reacted_disagree", "reacted_not_applicable", "composer_withheld");
    }

    @Test
    void shouldCountFeedbackThatIsWithheldWhenItIsCreatedWithItsReason() {
        var withheld = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .destination(FeedbackDestination.CONVERSATION)
                .state(FeedbackState.WITHHELD)
                .stopReason(FeedbackStopReason.VOLUME_CAPPED)
                .build();

        outcomes.created(withheld);
        outcomes.created(row(FeedbackState.READY, null));

        assertThat(registry.get(FeedbackMetrics.FEEDBACK_SETTLED)
                        .tags("destination", "conversation", "state", "withheld", "reason", "volume_capped")
                        .counter()
                        .count())
                .isEqualTo(1);
        assertThat(registry.get(FeedbackMetrics.FEEDBACK_SETTLED).counters().stream()
                        .mapToDouble(counter -> counter.count())
                        .sum())
                .isEqualTo(1);
    }

    /** A failed text for one person says that there was something private to say, so only a number remains of it. */
    @Test
    void shouldCountFeedbackThatCouldNotBeWrittenAndLogNothing() {
        assertThat(registry.get(FeedbackMetrics.FEEDBACK_SETTLED)
                        .tags("state", "withheld", "reason", "not_written")
                        .counters())
                .as("each destination starts at zero, so an alert sees the first failure")
                .hasSize(FeedbackDestination.values().length)
                .allSatisfy(counter -> assertThat(counter.count()).isZero());

        try (var logs = new LogCapture(FeedbackOutcomes.class)) {
            outcomes.notWritten(FeedbackDestination.ON_WORK);
            assertThat(logs.events("feedback.copy.settled")).isEmpty();
        }

        assertThat(settled("withheld", "not_written")).isEqualTo(1);
    }

    @Test
    void shouldDeliverPracticePageFeedbackAtItsFirstReadWithoutAPostedCopy() {
        var row = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .destination(FeedbackDestination.PRACTICE_PAGE)
                .state(FeedbackState.READY)
                .build();
        when(feedback.recordFirstRead(anyLong(), any(), anyLong(), any(), any(), any(), any()))
                .thenReturn(1);
        review(row, ReviewOrigin.REQUEST);

        assertThat(outcomes.firstRead(row, 7, ORDERED.plusSeconds(5))).isTrue();

        assertThat(registry.get(FeedbackMetrics.FEEDBACK_SETTLED)
                        .tags("destination", "practice_page", "state", "delivered", "reason", "none")
                        .counter()
                        .count())
                .isEqualTo(1);
        assertThat(firstDeliveries()).as("a read posts no copy").isZero();
    }

    @Test
    void shouldLabelAnApprovedConversationDeliveryAndCountAPostBeforeItsOccasionAsNoWait() {
        var row = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .destination(FeedbackDestination.CONVERSATION)
                .state(FeedbackState.UNCONFIRMED)
                .build();
        when(feedback.updateDelivery(anyLong(), any(), any(), any(), any())).thenReturn(1);
        review(row, ReviewOrigin.REQUEST);
        when(decisions.findLatestApproval(1, row.getId()))
                .thenReturn(Optional.of(FeedbackDecision.builder()
                        .action(FeedbackDecisionAction.APPROVE)
                        .build()));

        outcomes.update(row, FeedbackState.DELIVERED, null, ORDERED.minusSeconds(5));

        Timer delay = registry.get(FeedbackMetrics.REVIEW_FIRST_DELIVERY)
                .tags("trigger", "request", "approval", "approved")
                .timer();
        assertThat(delay.count()).isEqualTo(1);
        assertThat(delay.totalTime(TimeUnit.SECONDS)).isZero();
    }

    @Test
    void shouldCountExpiredConversationFeedbackAsWithheld() {
        var row = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .destination(FeedbackDestination.CONVERSATION)
                .state(FeedbackState.READY)
                .build();
        when(feedback.expireConversation(anyLong(), any(), any())).thenReturn(1);

        outcomes.expireConversation(row, ORDERED);

        assertThat(registry.get(FeedbackMetrics.FEEDBACK_SETTLED)
                        .tags("destination", "conversation", "state", "withheld", "reason", "conversation_expired")
                        .counter()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void shouldReportOnlyFeedbackForTheWorkThatBecomesWithheld() {
        when(feedback.updateDelivery(anyLong(), any(), any(), any(), any())).thenReturn(1);
        var prepared = row(FeedbackState.WITHHELD, null);
        var stopped = row(FeedbackState.READY, null);
        var failed = row(FeedbackState.READY, null);
        var onPage = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .destination(FeedbackDestination.PRACTICE_PAGE)
                .state(FeedbackState.READY)
                .build();

        outcomes.created(prepared);
        outcomes.update(stopped, FeedbackState.WITHHELD, FeedbackStopReason.WORK_COPY_OFF, null);
        outcomes.update(failed, FeedbackState.FAILED, null, null);
        outcomes.update(onPage, FeedbackState.WITHHELD, FeedbackStopReason.FEEDBACK_OFF, null);

        verify(reviews).settledOnWork(1, prepared.getReviewId());
        verify(reviews).settledOnWork(1, stopped.getReviewId());
        verify(reviews, never()).settledOnWork(1, failed.getReviewId());
        verify(reviews, never()).settledOnWork(1, onPage.getReviewId());
    }

    @Test
    void shouldReportWithheldFeedbackAgainOnlyWhenItsReasonChanges() {
        when(feedback.updateDelivery(anyLong(), any(), any(), any(), any())).thenReturn(1);
        var unmarked = markedIncorrect();
        var stillMarked = markedIncorrect();

        outcomes.update(unmarked, FeedbackState.WITHHELD, FeedbackStopReason.WORK_COPY_OFF, null);
        outcomes.update(stillMarked, FeedbackState.WITHHELD, FeedbackStopReason.RESULT_MARKED_INCORRECT, null);

        verify(reviews).settledOnWork(1, unmarked.getReviewId());
        verify(reviews, never()).settledOnWork(1, stillMarked.getReviewId());
        assertThat(settled("withheld", "work_copy_off")).isZero();
    }

    private static Feedback markedIncorrect() {
        return Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.WITHHELD)
                .stopReason(FeedbackStopReason.RESULT_MARKED_INCORRECT)
                .build();
    }

    private void review(Feedback row, ReviewOrigin origin) {
        when(reviews.timing(1, row.getReviewId())).thenReturn(Optional.of(new FeedbackReviews.Timing(origin, ORDERED)));
    }

    private long firstDeliveries() {
        return registry.get(FeedbackMetrics.REVIEW_FIRST_DELIVERY).timers().stream()
                .mapToLong(Timer::count)
                .sum();
    }

    private static Feedback row(FeedbackState state, @Nullable Instant deliveredAt) {
        return Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .destination(FeedbackDestination.ON_WORK)
                .state(state)
                .deliveredAt(deliveredAt)
                .build();
    }

    private double settled(String state, String reason) {
        return registry.get(FeedbackMetrics.FEEDBACK_SETTLED)
                .tags("destination", "on_work", "state", state, "reason", reason)
                .counter()
                .count();
    }
}
