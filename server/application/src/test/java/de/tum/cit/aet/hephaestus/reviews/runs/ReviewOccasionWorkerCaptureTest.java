package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.events.ItemEventLedgerProperties;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OccasionKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewStarts;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.triggers.ReviewOccasionWorker;
import de.tum.cit.aet.hephaestus.reviews.triggers.ReviewReplacement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.context.ApplicationEventPublisher;

/**
 * A capture failure that can never pass ends the occasion withheld for its reason and completes the event's
 * publication. A capture fault leaves the wake for another attempt.
 */
@Tag("unit")
class ReviewOccasionWorkerCaptureTest {

    private static final long WORKSPACE = 7L;
    private static final long ITEM = 11L;
    private static final Instant NOW = Instant.parse("2026-11-25T12:00:00Z");
    private static final ItemEventName PUSHED = new ItemEventName("github.pull_request.synchronized");
    private static final ItemKind KIND = new ItemKind("github.pull_request");

    private final ReviewOccasions events = mock(ReviewOccasions.class);
    private final ProductItemQuery items = mock(ProductItemQuery.class);
    private final WorkspaceQueries workspaces = mock(WorkspaceQueries.class);
    private final ReviewService reviews = mock(ReviewService.class);
    private final ItemDescriptorRegistry itemOptions = mock(ItemDescriptorRegistry.class);
    private final ReviewWindows windows = spy(new ReviewWindows(
            Clock.fixed(NOW, ZoneOffset.UTC),
            new Binder(new MapConfigurationPropertySource())
                    .bindOrCreate("hephaestus.item-event-ledger", ItemEventLedgerProperties.class),
            itemOptions));
    private final ReviewRequestTransactions transactions = mock(ReviewRequestTransactions.class);
    private final ReviewRepository reviewRows = mock(ReviewRepository.class);
    private final ReviewStart starts = mock(ReviewStart.class);
    private final ReviewFreshness freshness = mock(ReviewFreshness.class);
    private final UUID occasion = UUID.randomUUID();
    private final ReviewRequest.OccasionClaim claim = new ReviewRequest.OccasionClaim(occasion, UUID.randomUUID());

    private final ReviewOccasionWorker listener = new ReviewOccasionWorker(
            new ReviewStarts(true),
            events,
            windows,
            items,
            workspaces,
            reviews,
            reviewRows,
            Clock.fixed(NOW, ZoneOffset.UTC),
            transactions,
            new ReviewReplacement(
                    reviewRows, workspaces, transactions, starts, freshness, mock(ApplicationEventPublisher.class)));

    @ParameterizedTest
    @CsvSource({
        "VERSION_UNAVAILABLE, OCCASION_EVIDENCE_UNAVAILABLE",
        "ITEM_REMOVED, ITEM_GONE",
        "ITEM_NOT_VISIBLE, ITEM_NOT_VISIBLE",
        "OCCASION_EVIDENCE_UNAVAILABLE, OCCASION_EVIDENCE_UNAVAILABLE",
        "UNREADABLE_FILE_KIND, OCCASION_EVIDENCE_UNAVAILABLE",
        "STORED_RECORD_INVALID, OCCASION_EVIDENCE_UNAVAILABLE",
    })
    void shouldRecordTheStopOfAnOccasionThatCanNeverBePinnedWithoutFailingThePublication(
            ItemCaptureCode code, ReviewRequestReason reason) {
        offer(code);

        assertThatCode(() -> listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim))
                .doesNotThrowAnyException();

        verify(events).decide(WORKSPACE, occasion, ItemEventState.RECORDED, ItemEventState.WITHHELD, reason);
    }

    /** An erasure holds the fence and locks its reviews before the workspace row, which the replacement holds first. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldReplaceAStaleQueuedReviewOnlyWhileNoErasureRuns(boolean shared) {
        offer(ItemCaptureCode.ITEM_NOT_VISIBLE);
        var stale = UUID.randomUUID();
        when(reviewRows.findQueuedEventReviewIds(WORKSPACE, ITEM)).thenReturn(List.of(stale));
        when(freshness.capturedCurrentness(WORKSPACE, stale)).thenReturn(Currentness.STALE);
        when(transactions.tryShareContext(WORKSPACE)).thenReturn(shared);

        listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim);

        verify(starts, times(shared ? 1 : 0)).replaceByNewerOccasion(WORKSPACE, stale);
    }

    @Test
    void shouldReportAnInvalidStoredRecordWhenItWithholdsTheOccasion() {
        offer(ItemCaptureCode.STORED_RECORD_INVALID);

        listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim);

        verify(events)
                .reportInvalidRecord(
                        eq(WORKSPACE),
                        eq(ITEM),
                        eq(occasion),
                        argThat(invalid -> invalid.code() == ItemCaptureCode.STORED_RECORD_INVALID));
    }

    @ParameterizedTest
    @EnumSource(
            value = ItemCaptureCode.class,
            names = {"VERSION_UNAVAILABLE", "OCCASION_EVIDENCE_UNAVAILABLE", "UNREADABLE_FILE_KIND"})
    void shouldReportNoRecordForAnotherWithheldOccasion(ItemCaptureCode code) {
        offer(code);

        listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim);

        verify(events, never()).reportInvalidRecord(anyLong(), anyLong(), any(), any());
    }

    @ParameterizedTest
    @EnumSource(
            value = ItemCaptureCode.class,
            names = {"SOURCE_NOT_READY", "CAPTURE_FAILED", "CHECKOUT_UNVERIFIED"})
    void shouldFailThePublicationOfACaptureFaultAndDecideNothing(ItemCaptureCode code) {
        offer(code);

        assertThatThrownBy(() -> listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim))
                .isInstanceOf(ItemCaptureException.class);

        verify(events, never()).decide(anyLong(), any(), any(), any(), any());
    }

    /** The ledger offers an open occasion every hour, so a failed publication would only end as an alert. */
    @Test
    void shouldCompleteThePublicationAndDecideNothingWhileTheToolRefusesTheWork() {
        offer(ItemCaptureCode.SOURCE_NOT_READY);
        when(items.refusedForNow(new ItemRef(WORKSPACE, ITEM, KIND, null))).thenReturn(true);

        assertThatCode(() -> listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim))
                .doesNotThrowAnyException();

        verify(events, never()).decide(anyLong(), any(), any(), any(), any());
    }

    /** Neither the unread work nor its unread commits is a reason against the work while its provider pauses the tool. */
    @Test
    void shouldCompleteThePublicationAndDecideNothingWhileTheProviderPausesTheTool() {
        offer(ItemCaptureCode.SOURCE_NOT_READY);
        when(items.toolPaused(new ItemRef(WORKSPACE, ITEM, KIND, null))).thenReturn(true);

        assertThatCode(() -> listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim))
                .doesNotThrowAnyException();

        doThrow(new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                        ReviewRefusal.NO_PRACTICE,
                        ReviewRequestReason.COMMITS_UNREADABLE))
                .when(reviews)
                .request(any());

        assertThatCode(() -> listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim))
                .doesNotThrowAnyException();

        verify(events, never()).decide(anyLong(), any(), any(), any(), any());
    }

    @Test
    void shouldPassOnTheSameFailureWhenAReviewDependencyIsMissingAndTheItemRemainsVisible() {
        offer(ItemCaptureCode.CAPTURE_FAILED);
        when(transactions.lockItemIfPresent(WORKSPACE, ITEM)).thenReturn(true);
        var missing = new EntityNotFoundException("Review dependency");
        doThrow(missing).when(reviews).request(any());

        assertThatThrownBy(() -> listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim))
                .isSameAs(missing);

        verify(events, never()).decide(anyLong(), any(), any(), any(), any());
    }

    @Test
    void shouldDecideNothingWhenAnotherOfferDecidedTheNewestOccasionBeforeTheRefusalSettles() {
        offer(ItemCaptureCode.ITEM_NOT_VISIBLE);
        // The other offer's review decided the occasion after this window was read.
        var open = new ReviewOccasions.Open(occasion, PUSHED, "head", ItemEventState.RECORDED, null, NOW, NOW);
        when(events.ready(WORKSPACE, ITEM)).thenReturn(List.of(open)).thenReturn(List.of());

        assertThatCode(() -> listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim))
                .doesNotThrowAnyException();

        verify(events, never()).decide(anyLong(), any(), any(), any(), any());
    }

    @Test
    void shouldWithholdAWithdrawnItemsOccasionAsNotVisibleNeverAsGone() {
        offer(ItemCaptureCode.ITEM_NOT_VISIBLE);
        // The workspace withdrew the repository: its pull request left the index, and it can still exist.
        when(items.find(WORKSPACE, ITEM)).thenReturn(Optional.empty());

        assertThatCode(() -> listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim))
                .doesNotThrowAnyException();

        verify(events)
                .decide(
                        WORKSPACE,
                        occasion,
                        ItemEventState.RECORDED,
                        ItemEventState.WITHHELD,
                        ReviewRequestReason.ITEM_NOT_VISIBLE);
        verify(reviews, never()).request(any());
    }

    @Test
    void shouldLeaveAnOccasionThatItsReviewAlreadyStartedWhenItsItemLeavesTheIndex() {
        offer(ItemCaptureCode.ITEM_NOT_VISIBLE);
        when(items.find(WORKSPACE, ITEM)).thenReturn(Optional.empty());
        when(events.find(WORKSPACE, occasion))
                .thenReturn(Optional.of(new ReviewOccasions.View(PUSHED, "head", ItemEventState.STARTED, NOW)));

        assertThatCode(() -> listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim))
                .doesNotThrowAnyException();

        verify(events, never()).decide(anyLong(), any(), any(), any(), any());
    }

    @Test
    void shouldWithholdOnlyTheOccasionWhoseCaptureStoppedAndKeepTheOlderOneEligible() {
        var older = twoOccasionWindow(ItemCaptureCode.OCCASION_EVIDENCE_UNAVAILABLE);

        assertThatCode(() -> listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim))
                .doesNotThrowAnyException();

        verify(events)
                .decide(
                        WORKSPACE,
                        occasion,
                        ItemEventState.RECORDED,
                        ItemEventState.WITHHELD,
                        ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE);
        verify(events, never()).decide(eq(WORKSPACE), eq(older), any(), any(), any());
    }

    @Test
    void shouldWaitOnlyOnTheOccasionWhosePinRefusedConsent() {
        var older = twoOccasionWindow(ItemCaptureCode.CONSENT_WITHHELD);

        assertThatCode(() -> listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim))
                .doesNotThrowAnyException();

        verify(events)
                .decide(
                        WORKSPACE,
                        occasion,
                        ItemEventState.RECORDED,
                        ItemEventState.WAITING,
                        ReviewRequestReason.CONSENT_WITHHELD);
        verify(events, never()).decide(eq(WORKSPACE), eq(older), any(), any(), any());
    }

    @Test
    void shouldRetryAnOccasionThatWaitsForConsentAtItsOwnReadinessEdge() {
        offer(ItemCaptureCode.CONSENT_WITHHELD);
        when(itemOptions.occasion(KIND, PUSHED)).thenReturn(OccasionKind.MILESTONE);
        when(events.find(WORKSPACE, occasion))
                .thenReturn(Optional.of(new ReviewOccasions.View(PUSHED, "head", ItemEventState.WAITING, NOW)));
        when(events.ready(WORKSPACE, ITEM))
                .thenReturn(List.of(new ReviewOccasions.Open(
                        occasion,
                        PUSHED,
                        "head",
                        ItemEventState.WAITING,
                        ReviewRequestReason.CONSENT_WITHHELD,
                        NOW,
                        NOW)));
        doReturn(UUID.randomUUID()).when(reviews).request(any());

        listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim);

        verify(windows, never()).windowCloses(any(), any());
        verify(reviews)
                .request(argThat(request -> occasion.equals(request.eventId())
                        && request.coalesced().isEmpty()));
    }

    @Test
    void shouldKeepAnOlderConsentReasonWhileTheNewerOccasionJoinsTheQuietWindow() {
        var older = twoOccasionWindow(ItemCaptureCode.CONSENT_WITHHELD);
        var newest = new ReviewOccasions.Open(occasion, PUSHED, "head", ItemEventState.RECORDED, null, NOW, NOW);
        when(events.ready(WORKSPACE, ITEM))
                .thenReturn(List.of(
                        new ReviewOccasions.Open(
                                older,
                                PUSHED,
                                "earlier",
                                ItemEventState.WAITING,
                                ReviewRequestReason.CONSENT_WITHHELD,
                                NOW.minusSeconds(60),
                                NOW),
                        newest));
        var closes = NOW.plusSeconds(60);
        doReturn(closes).when(windows).windowCloses(KIND, List.of(newest));

        listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim);

        verify(events).hold(WORKSPACE, ITEM, List.of(newest), ReviewRequestReason.QUIET_WINDOW, closes);
        verify(reviews, never()).request(any());
    }

    @Test
    void shouldLeaveTheWindowToTheReviewWhenTheRequestRecordsOrReplaysIt() {
        var older = twoOccasionWindow(ItemCaptureCode.OCCASION_EVIDENCE_UNAVAILABLE);
        // Recorded or replayed: the review's own transaction decided its window.
        doReturn(UUID.randomUUID()).when(reviews).request(any());

        assertThatCode(() -> listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim))
                .doesNotThrowAnyException();

        verify(events, never()).decide(anyLong(), any(), any(), any(), any());
        verify(reviews)
                .request(argThat(
                        request -> request.coalesced().equals(Set.of(older)) && occasion.equals(request.eventId())));
    }

    @Test
    void shouldKeepTheOlderOccasionEligibleWhenThePinRefusesTheNewestOnesMissingRecord() {
        var older = twoOccasionWindow(ItemCaptureCode.OCCASION_EVIDENCE_UNAVAILABLE);
        // The real pin wraps the newest occasion's missing record as an ineligible request.
        doThrow(new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                        ReviewRefusal.OCCASION_EVIDENCE_UNAVAILABLE,
                        ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE,
                        new ItemCaptureException(ItemCaptureCode.OCCASION_EVIDENCE_UNAVAILABLE, "expired")))
                .when(reviews)
                .request(any());

        assertThatCode(() -> listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim))
                .doesNotThrowAnyException();

        verify(events)
                .decide(
                        WORKSPACE,
                        occasion,
                        ItemEventState.RECORDED,
                        ItemEventState.WITHHELD,
                        ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE);
        verify(events, never()).decide(eq(WORKSPACE), eq(older), any(), any(), any());
    }

    @Test
    void shouldWithholdEveryOccasionOfARefusedWindowForItsOwnReasonNeverAsCoalesced() {
        var older = twoOccasionWindow(ItemCaptureCode.OCCASION_EVIDENCE_UNAVAILABLE);
        doThrow(new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                        ReviewRefusal.NO_PRACTICE,
                        ReviewRequestReason.NO_ACTIVE_PRACTICE,
                        null))
                .when(reviews)
                .request(any());

        assertThatCode(() -> listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim))
                .doesNotThrowAnyException();

        for (var id : List.of(older, occasion))
            verify(events)
                    .decide(
                            WORKSPACE,
                            id,
                            ItemEventState.RECORDED,
                            ItemEventState.WITHHELD,
                            ReviewRequestReason.NO_ACTIVE_PRACTICE);
        verify(events, never()).decide(anyLong(), any(), any(), any(), eq(ReviewRequestReason.COALESCED));
    }

    /** The wait ends with a link or with a readable mirror, so each occasion of the window still selects then. */
    @ParameterizedTest
    @CsvSource({"COMMIT_AUTHOR_UNKNOWN, COMMIT_AUTHOR_UNKNOWN", "COMMITS_UNREADABLE, COMMITS_UNREADABLE"})
    void shouldKeepTheWholeWindowWaitingWhileTheCommitsNameNobodyKnown(
            ReviewRequestReason reason, ReviewRefusal refusal) {
        var older = twoOccasionWindow(ItemCaptureCode.OCCASION_EVIDENCE_UNAVAILABLE);
        doThrow(new ReviewRequestRejected(ReviewRequestRejected.Reason.ITEM_INELIGIBLE, refusal, reason))
                .when(reviews)
                .request(any());

        assertThatCode(() -> listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim))
                .doesNotThrowAnyException();

        for (var id : List.of(older, occasion))
            verify(events).decide(WORKSPACE, id, ItemEventState.RECORDED, ItemEventState.WAITING, reason);
    }

    @Test
    void shouldWithholdOnlyTheNewestOccasionWhenItsVersionConflicts() {
        var older = twoOccasionWindow(ItemCaptureCode.OCCASION_EVIDENCE_UNAVAILABLE);
        doThrow(new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.REQUEST_CONFLICT, "The event version does not match the review."))
                .when(reviews)
                .request(any());

        assertThatCode(() -> listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim))
                .doesNotThrowAnyException();

        verify(events)
                .decide(
                        WORKSPACE,
                        occasion,
                        ItemEventState.RECORDED,
                        ItemEventState.WITHHELD,
                        ReviewRequestReason.VERSION_SUPERSEDED);
        verify(events, never()).decide(eq(WORKSPACE), eq(older), any(), any(), any());
    }

    /** A two-occasion window, the recorded occasion newest; the request fails to pin with {@code code}. */
    private UUID twoOccasionWindow(ItemCaptureCode code) {
        offer(code);
        var older = UUID.randomUUID();
        when(itemOptions.occasion(KIND, PUSHED)).thenReturn(OccasionKind.MILESTONE);
        when(events.ready(WORKSPACE, ITEM))
                .thenReturn(List.of(
                        new ReviewOccasions.Open(
                                older, PUSHED, "head", ItemEventState.RECORDED, null, NOW.minusSeconds(60), NOW),
                        new ReviewOccasions.Open(occasion, PUSHED, "head", ItemEventState.RECORDED, null, NOW, NOW)));
        doReturn(NOW.minusSeconds(1)).when(windows).windowCloses(eq(KIND), any());
        return older;
    }

    @Test
    void shouldCompleteAPublicationWhoseOccasionTheLedgerNoLongerHolds() {
        when(events.find(WORKSPACE, occasion)).thenReturn(Optional.empty());

        assertThatCode(() -> listener.on(new ItemEventRecorded(WORKSPACE, occasion, ITEM), claim))
                .doesNotThrowAnyException();

        verify(reviews, never()).request(any());
    }

    /** One recorded occasion at its readiness edge, whose review request fails to pin with {@code code}. */
    @SuppressWarnings("unchecked")
    private void offer(ItemCaptureCode code) {
        when(events.owns(WORKSPACE, ITEM, claim)).thenReturn(true);
        when(events.find(WORKSPACE, occasion))
                .thenReturn(Optional.of(new ReviewOccasions.View(PUSHED, "head", ItemEventState.RECORDED, NOW)));
        when(transactions.write(any())).thenAnswer(call -> ((Supplier<Object>) call.getArgument(0)).get());
        doAnswer(call -> {
                    ((Runnable) call.getArgument(0)).run();
                    return null;
                })
                .when(transactions)
                .run(any());
        when(workspaces.findByIdForUpdate(WORKSPACE))
                .thenReturn(Optional.of(mock(WorkspaceQueries.ReviewWorkspace.class)));
        when(items.find(WORKSPACE, ITEM)).thenReturn(Optional.of(new ItemRef(WORKSPACE, ITEM, KIND, null)));
        when(itemOptions.occasion(KIND, PUSHED)).thenReturn(OccasionKind.IMMEDIATE);
        when(events.ready(WORKSPACE, ITEM))
                .thenReturn(List.of(
                        new ReviewOccasions.Open(occasion, PUSHED, "head", ItemEventState.RECORDED, null, NOW, NOW)));
        when(events.decide(anyLong(), any(), any(), any(), any())).thenReturn(true);
        when(reviews.request(any())).thenThrow(new ItemCaptureException(code, "unavailable"));
    }
}
