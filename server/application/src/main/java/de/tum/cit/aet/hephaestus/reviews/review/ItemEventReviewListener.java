package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.ResultCurrentness;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCancellationRequested;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStart;
import de.tum.cit.aet.hephaestus.work.api.ItemEventOffered;
import de.tum.cit.aet.hephaestus.work.api.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemSourceObserved;
import de.tum.cit.aet.hephaestus.work.api.OccasionSettlement;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventState;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ItemEventReviewListener {
    private static final Logger log = LoggerFactory.getLogger(ItemEventReviewListener.class);

    private final ItemEventService events;
    private final ProductItemQuery items;
    private final WorkspaceQueries workspaces;
    private final ReviewService reviews;
    private final ReviewRepository reviewRows;
    private final ResultCurrentness currentness;
    private final ItemDescriptorRegistry itemOptions;
    private final Clock clock;
    private final ReviewRequestTransactions transactions;
    private final ReviewStart starts;
    private final ReviewFreshness freshness;
    private final ApplicationEventPublisher publisher;

    /**
     * Each step that can fetch from the provider runs with no transaction: the stale results' source reads, and the
     * review request. Under the workspace lock, an item that left the index settles the newest occasion. An
     * unavailable model leaves the window waiting. Both outcomes complete the publication, as does a capture
     * failure that {@link OccasionSettlement} records as an occasion's stop. Other faults leave it for retry.
     */
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ItemEventRecorded recorded) {
        review(recorded);
    }

    /** A failed wake leaves the occasion for its next ledger retry. */
    @Async
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @TransactionalEventListener
    public void onOffered(ItemEventOffered offered) {
        try {
            review(new ItemEventRecorded(offered.workspaceId(), offered.eventId(), offered.itemId()));
        } catch (RuntimeException failure) {
            log.atWarn()
                    .addKeyValue("event.name", "practice_review.occasion_offer_failed")
                    .addKeyValue("error.type", failure.getClass().getName())
                    .log("The occasion offer failed and will be tried again from the ledger");
        }
    }

    private void review(ItemEventRecorded recorded) {
        long workspaceId = recorded.workspaceId();
        long itemId = recorded.itemId();
        // A publication sent again after the ledger dropped its occasion has nothing left to decide.
        var found = events.find(workspaceId, recorded.eventId());
        if (found.isEmpty()) return;
        var event = found.orElseThrow();
        var stale = event.name().value().startsWith("scm.") ? currentness.stale(workspaceId, itemId) : Set.<UUID>of();
        var window = transactions.write(() -> {
            lockWorkspace(workspaceId);
            currentness.end(workspaceId, itemId, stale);
            return window(recorded);
        });
        window.ifPresent(ready -> edge(workspaceId, itemId, ready));
    }

    private record ReadyWindow(ItemKind kind, List<ItemEventService.Open> occasions) {}

    /**
     * The occasions that reach their readiness edge now, decided under the workspace lock. An occasion that waits, or
     * one with nothing to review, is decided here and gives none.
     */
    private Optional<ReadyWindow> window(ItemEventRecorded recorded) {
        var event = events.find(recorded.workspaceId(), recorded.eventId()).orElseThrow();
        var state = event.state();
        if (state.isTerminal()) return Optional.empty();
        var item = items.find(recorded.workspaceId(), recorded.itemId());
        if (item.isEmpty()) {
            settleWithdrawn(recorded.workspaceId(), recorded.itemId(), recorded.eventId(), state);
            return Optional.empty();
        }
        // The source pins the version later and offers the occasion again; the expiry bounds the wait.
        if (event.itemVersion() == null) return Optional.empty();
        var kind = item.orElseThrow().kind();
        var open = events.open(recorded.workspaceId(), recorded.itemId());
        var offered = open.stream()
                .filter(waiting -> waiting.id().equals(recorded.eventId()))
                .findFirst()
                .orElse(null);
        if (offered == null) return Optional.empty();
        if (!itemOptions.occasion(kind, event.name()).joinsWindow())
            return Optional.of(new ReadyWindow(kind, List.of(offered)));
        var window = open.stream()
                .filter(waiting -> itemOptions.occasion(kind, waiting.name()).joinsWindow())
                .toList();
        if (window.isEmpty()) return Optional.empty();
        var newest = window.getLast();
        if (OccasionSettlement.keeps(newest.reason())) return Optional.of(new ReadyWindow(kind, window));
        // Occasions that wait for people already reached a readiness edge. They join selection but keep their reason
        // if a newer occasion opens a quiet window.
        var joining = window.stream()
                .filter(waiting -> !OccasionSettlement.keeps(waiting.reason()))
                .toList();
        var closes = events.windowCloses(kind, joining);
        if (closes.isAfter(clock.instant())) {
            apply(
                    recorded.workspaceId(),
                    recorded.itemId(),
                    joining,
                    newest.id(),
                    new Settlement(OccasionSettlement.Outcome.QUIET, null),
                    closes);
            return Optional.empty();
        }
        return Optional.of(new ReadyWindow(kind, window));
    }

    private void settleWithdrawn(long workspaceId, long itemId, UUID eventId, ItemEventState state) {
        if (state.isTerminal()) return;
        var outcome = reviewRows
                        .findCommittedEventIds(workspaceId, itemId, List.of(eventId))
                        .contains(eventId)
                ? OccasionSettlement.Outcome.REPLAYED
                : OccasionSettlement.Outcome.WITHDRAWN;
        if (OccasionSettlement.next(state, OccasionSettlement.Role.NEWEST, outcome, null)
                        .orElseThrow()
                instanceof OccasionSettlement.Next.Decide decision)
            decide(workspaceId, eventId, state, decision.state(), decision.reason());
    }

    /**
     * The readiness edge of a window: one review at its newest occasion runs what every occasion of the window selects
     * and is ready, and the older occasions are coalesced into it. The review's own transaction decides them
     * ({@link OccasionSettlement.Outcome#RECORDED}). A practice that an earlier review of the item still measures holds
     * the window until that review ends.
     */
    private void edge(long workspaceId, long itemId, ReadyWindow ready) {
        var window = ready.occasions();
        replaceMoved(workspaceId, itemId);
        var newest = window.getLast();
        RuntimeException refusal;
        try {
            reviews.request(ReviewRequest.builder()
                    .workspaceId(workspaceId)
                    .itemId(itemId)
                    .kind(ReviewKind.ITEM)
                    .version(new ItemVersion(newest.itemVersion(), null))
                    .origin(ReviewOrigin.EVENT)
                    .eventId(newest.id())
                    .practiceIds(List.of())
                    .occasions(window.stream().map(ItemEventService.Open::name).collect(Collectors.toSet()))
                    .coalesced(window.stream()
                            .map(ItemEventService.Open::id)
                            .filter(id -> !id.equals(newest.id()))
                            .collect(Collectors.toSet()))
                    .build());
            // A recorded or replayed review has decided its own window. An older occasion that it did not
            // coalesce stays open, and the ledger offers it again.
            return;
        } catch (EntityNotFoundException missing) {
            boolean withdrawn = transactions.write(() -> {
                lockWorkspace(workspaceId);
                if (items.find(workspaceId, itemId).isPresent()) return false;
                events.find(workspaceId, newest.id())
                        .ifPresent(event -> settleWithdrawn(workspaceId, itemId, newest.id(), event.state()));
                return true;
            });
            if (!withdrawn) throw missing;
            return;
        } catch (ReviewRequestRejected | ItemCaptureException stopped) {
            refusal = stopped;
        }
        // Nothing is decided: the ledger offers the open occasions again until the tool accepts this server.
        if (refusal instanceof ItemCaptureException unread
                && unread.code() == ItemCaptureCode.SOURCE_NOT_READY
                && items.find(workspaceId, itemId)
                        .filter(item -> items.refusedForNow(item) || items.toolPaused(item))
                        .isPresent()) return;
        if (refusal instanceof ReviewRequestRejected unread
                && unread.eventReason() == ReviewRequestReason.COMMITS_UNREADABLE
                && items.find(workspaceId, itemId).filter(items::toolPaused).isPresent()) return;
        var settlement = settlement(refusal);
        if (refusal instanceof ItemCaptureException invalid && invalid.code() == ItemCaptureCode.STORED_RECORD_INVALID)
            events.reportInvalidRecord(workspaceId, itemId, newest.id(), invalid);
        transactions.run(() -> {
            lockWorkspace(workspaceId);
            var ids = window.stream().map(ItemEventService.Open::id).collect(Collectors.toSet());
            // Another offer of the item may have decided some of these occasions since the window was read.
            var open = events.open(workspaceId, itemId).stream()
                    .filter(waiting -> ids.contains(waiting.id()))
                    .toList();
            // The refusal was for the window's newest occasion. Once another offer decided it, it decides nothing.
            if (open.stream().noneMatch(waiting -> waiting.id().equals(newest.id()))) return;
            apply(
                    workspaceId,
                    itemId,
                    open,
                    newest.id(),
                    settlement,
                    clock.instant().plus(events.quietWindow(ready.kind())));
        });
    }

    /**
     * Ends each queued event review of the item that this window's occasions replace because its sources moved, before
     * the window asks for its own review. Otherwise the stale review would hold the window until its claim, and the
     * newer occasion would join the queue only then. Its queued job ends without a claim. The sources are read first,
     * with no lock; the replacement checks them again under the workspace lock.
     */
    private void replaceMoved(long workspaceId, long itemId) {
        var moved = reviewRows.findQueuedEventReviewIds(workspaceId, itemId).stream()
                .filter(reviewId -> freshness.capturedCurrentness(workspaceId, reviewId) == Currentness.STALE)
                .toList();
        if (moved.isEmpty()) return;
        transactions.run(() -> {
            lockWorkspace(workspaceId);
            // An erasure locks the reviews of its work before the workspace row, so nobody waits for it here. It ends
            // those reviews itself. One of other work is replaced at its claim, or when the event is offered again.
            if (!transactions.tryShareContext(workspaceId)) return;
            for (var reviewId : moved) {
                var stop = starts.replaceByNewerOccasion(workspaceId, reviewId);
                if (stop != null) publisher.publishEvent(new ReviewCancellationRequested(reviewId, workspaceId, stop));
            }
        });
    }

    private record Settlement(
            OccasionSettlement.Outcome outcome, @Nullable ReviewRequestReason reason) {}

    /** The outcome of a refused request. A fault fails the publication, which is sent again. */
    private static Settlement settlement(RuntimeException stop) {
        if (stop instanceof ItemCaptureException capture)
            return switch (capture.code()) {
                case ITEM_REMOVED ->
                    new Settlement(OccasionSettlement.Outcome.ITEM_UNAVAILABLE, ReviewRequestReason.ITEM_GONE);
                case ITEM_NOT_VISIBLE ->
                    new Settlement(OccasionSettlement.Outcome.ITEM_UNAVAILABLE, ReviewRequestReason.ITEM_NOT_VISIBLE);
                // An unavailable pin says nothing about whether the work changed: a replaced connection reaches it too.
                // Nor does a record that Hephaestus cannot read, for its kind or for an invalid stored copy: no retry
                // reads it, so the newest occasion has no usable record, and the older ones keep theirs.
                case VERSION_UNAVAILABLE, OCCASION_EVIDENCE_UNAVAILABLE, UNREADABLE_FILE_KIND, STORED_RECORD_INVALID ->
                    new Settlement(OccasionSettlement.Outcome.OCCASION_UNAVAILABLE, null);
                // The pinned evidence is too large for every attempt, so no retry can pass. It concerns the newest
                // occasion's version only.
                case SOURCE_TOO_LARGE ->
                    new Settlement(OccasionSettlement.Outcome.REFUSED_NEWEST, ReviewRequestReason.EVIDENCE_TOO_LARGE);
                case CONSENT_WITHHELD ->
                    new Settlement(OccasionSettlement.Outcome.WAIT_NEWEST, ReviewRequestReason.CONSENT_WITHHELD);
                case SOURCE_NOT_READY, CAPTURE_FAILED, CHECKOUT_UNVERIFIED -> throw capture;
            };
        var refusal = (ReviewRequestRejected) stop;
        if (refusal.eventReason() == ReviewRequestReason.REVIEW_IN_PROGRESS)
            return new Settlement(OccasionSettlement.Outcome.HOLD, null);
        // The pin wraps the newest occasion's missing record as an ineligible request: the older ones keep theirs.
        if (refusal.eventReason() == ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE)
            return new Settlement(OccasionSettlement.Outcome.OCCASION_UNAVAILABLE, null);
        ReviewRequestReason reason = switch (refusal.reason()) {
            case WORKSPACE_INACTIVE -> ReviewRequestReason.WORKSPACE_INACTIVE;
            case BUDGET_UNAVAILABLE -> ReviewRequestReason.BUDGET_EXHAUSTED;
            case MODEL_UNAVAILABLE -> ReviewRequestReason.MODEL_UNAVAILABLE;
            case SOURCE_UNAVAILABLE ->
                throw new IllegalStateException("Only a scan can lack a default branch", refusal);
            case ITEM_INELIGIBLE ->
                Objects.requireNonNullElse(refusal.eventReason(), ReviewRequestReason.NO_ACTIVE_PRACTICE);
            case REQUEST_CONFLICT -> ReviewRequestReason.VERSION_SUPERSEDED;
            // Nothing is decided: the event's publication fails, and the event is offered again.
            case PRACTICES_CHANGED, ERASURE_RUNNING -> throw refusal;
            case SCAN_ACTIVE, REF_UNSUPPORTED, VERSION_CHANGED ->
                throw new IllegalStateException("An item review cannot compete with a scan", refusal);
            case TRIAL_ACTIVE -> throw new IllegalStateException("Only a trial counts the active trials", refusal);
            case SETUP_UNAVAILABLE, SETUP_UNSUPPORTED ->
                throw new IllegalStateException("An event review has no review setup", refusal);
            case REQUESTER_QUOTA_EXHAUSTED ->
                throw new IllegalStateException("Only a team's request counts its requester's quota so", refusal);
            case MEMBER_AI_DECLINED ->
                throw new IllegalStateException("Only the person who asks reads their own AI choice", refusal);
        };
        // A refusal that can pass keeps the whole window waiting, so its occasions still select when it is retried. A
        // conflict concerns the newest occasion's version only.
        var outcome = refusal.reason().transientReason()
                        || reason == ReviewRequestReason.COMMIT_AUTHOR_UNKNOWN
                        || reason == ReviewRequestReason.COMMITS_UNREADABLE
                ? OccasionSettlement.Outcome.WAIT
                : refusal.reason() == ReviewRequestRejected.Reason.REQUEST_CONFLICT
                        ? OccasionSettlement.Outcome.REFUSED_NEWEST
                        : OccasionSettlement.Outcome.REFUSED;
        return new Settlement(outcome, reason);
    }

    /** Applies {@link OccasionSettlement#next} to each open occasion of the window, under the workspace lock. */
    private void apply(
            long workspaceId,
            long itemId,
            List<ItemEventService.Open> open,
            UUID newest,
            Settlement settlement,
            Instant holdUntil) {
        List<ItemEventService.Open> held = new ArrayList<>();
        ReviewRequestReason holdReason = null;
        var committed = settlement.outcome() == OccasionSettlement.Outcome.ITEM_UNAVAILABLE
                ? reviewRows.findCommittedEventIds(
                        workspaceId,
                        itemId,
                        open.stream().map(ItemEventService.Open::id).toList())
                : Set.<UUID>of();
        for (var waiting : open) {
            // A committed review proves its own occasion even when that occasion is older in this window.
            boolean replay = committed.contains(waiting.id());
            var role = replay || waiting.id().equals(newest)
                    ? OccasionSettlement.Role.NEWEST
                    : OccasionSettlement.Role.OLDER;
            var outcome = replay ? new Settlement(OccasionSettlement.Outcome.REPLAYED, null) : settlement;
            var next = OccasionSettlement.next(waiting.state(), role, outcome.outcome(), outcome.reason());
            if (next.isEmpty()) continue;
            switch (next.orElseThrow()) {
                case OccasionSettlement.Next.Decide decide ->
                    decide(workspaceId, waiting.id(), waiting.state(), decide.state(), decide.reason());
                case OccasionSettlement.Next.Hold hold -> {
                    held.add(waiting);
                    holdReason = hold.reason();
                }
            }
        }
        if (!held.isEmpty()) events.hold(workspaceId, itemId, held, Objects.requireNonNull(holdReason), holdUntil);
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ItemSourceObserved observed) {
        var stale = currentness.stale(observed.workspaceId(), observed.itemId());
        transactions.run(() -> {
            lockWorkspace(observed.workspaceId());
            currentness.end(observed.workspaceId(), observed.itemId(), stale);
        });
    }

    private void lockWorkspace(long workspaceId) {
        if (workspaces.findByIdForUpdate(workspaceId).isEmpty())
            throw new IllegalStateException("The event workspace no longer exists");
    }

    private void decide(
            long workspaceId,
            UUID eventId,
            ItemEventState from,
            ItemEventState to,
            @Nullable ReviewRequestReason reason) {
        if (!events.decide(workspaceId, eventId, from, to, reason))
            throw new IllegalStateException("The event changed while the workspace was locked");
    }
}
