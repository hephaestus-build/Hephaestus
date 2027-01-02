package de.tum.cit.aet.hephaestus.reviews.triggers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.reviews.checks.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewStarts;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewOccasions;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ItemEventReviewListenerTest {
    private static final Instant NOW = Instant.parse("2026-12-27T12:00:00Z");
    private static final ItemEventRecorded RECORDED = new ItemEventRecorded(1, UUID.randomUUID(), 2);

    private final ReviewRequestTransactions transactions = mock(ReviewRequestTransactions.class);
    private final ReviewDue due = mock(ReviewDue.class);
    private final ClosedIssueEdits closedIssues = mock(ClosedIssueEdits.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ItemEventReviewListener listener = new ItemEventReviewListener(
            mock(ReviewOccasions.class),
            mock(ItemIndexService.class),
            closedIssues,
            transactions,
            due,
            new ReviewStarts(true),
            new ReviewOccasionAttempts(meters),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void storeTheOccasion() {
        when(transactions.writeOfWorkspace(eq(RECORDED.workspaceId()), any())).thenReturn(true);
    }

    @Test
    void shouldCountAFailedClaimAndLeaveTheStoredOccasionToThePass() {
        assertThat(failures()).isZero();
        doThrow(new IllegalStateException()).when(due).run(1, 2, RECORDED.eventId(), NOW, true, Instant.EPOCH);

        assertThatCode(() -> listener.on(RECORDED)).doesNotThrowAnyException();

        assertThat(failures()).isOne();
    }

    @Test
    void shouldStartTheOtherWorkThatClosesAnEditedIssueWhenOneCannotBeRead() {
        when(closedIssues.closing(RECORDED)).thenReturn(List.of(3L, 4L));
        doThrow(new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "closed"))
                .when(closedIssues)
                .record(RECORDED, 3);

        listener.on(RECORDED);

        verify(closedIssues).record(RECORDED, 4);
        verify(due).run(1, 2, RECORDED.eventId(), NOW, true, Instant.EPOCH);
    }

    @Test
    void shouldRepeatThePublicationWhenTheOccasionCouldNotBeStored() {
        when(transactions.writeOfWorkspace(eq(RECORDED.workspaceId()), any())).thenThrow(new IllegalStateException());

        assertThatThrownBy(() -> listener.on(RECORDED)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldReportAFailedClaimToTheRecoveryThatAskedForIt() {
        doThrow(new IllegalStateException()).when(due).run(1, 2, RECORDED.eventId(), NOW, true, Instant.EPOCH);

        assertThatThrownBy(() -> listener.recover(RECORDED)).isInstanceOf(IllegalStateException.class);
    }

    private double failures() {
        return meters.get(PracticeMetrics.REVIEW_OCCASION_FAILURES).counter().count();
    }
}
