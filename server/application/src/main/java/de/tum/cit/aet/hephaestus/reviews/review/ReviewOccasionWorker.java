package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.ResultCurrentness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.work.api.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.work.api.ItemSourceObserved;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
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
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewOccasionWorker {

    private final ReviewStarts reviewStarts;
    private final ReviewOccasions events;
    private final ReviewWindows windows;
    private final ProductItemQuery items;
    private final WorkspaceQueries workspaces;
    private final ReviewService reviews;
    private final ReviewRepository reviewRows;
    private final ResultCurrentness currentness;
    private final Clock clock;
    private final ReviewRequestTransactions transactions;
    private final ReviewReplacement replacement;

    /**
     * Each step that can fetch from the provider runs with no transaction: the stale results' source reads, and the
     * review request. Under the workspace lock, an item that left the index settles the newest occasion. An
     * unavailable model leaves the window waiting. Both outcomes finish the check, as does a capture
     * failure that {@link OccasionSettlement} records as an occasion's stop. Other faults leave it for retry.
     */
    void on(ItemEventRecorded recorded, ReviewRequest.OccasionClaim claim) {
        long workspaceId = recorded.workspaceId();
        long itemId = recorded.itemId();
        // A publication sent again after the ledger dropped its occasion has nothing left to decide.
        var found = events.find(workspaceId, recorded.eventId());
        if (found.isEmpty()) return;
        var event = found.orElseThrow();
        var stale = event.name().value().startsWith("scm.") ? currentness.stale(workspaceId, itemId) : Set.<UUID>of();
        var window = transactions.write(() -> {
            lockWorkspace(workspaceId);
            transactions.lockItem(workspaceId, itemId);
            if (!events.owns(workspaceId, itemId, claim)) return Optional.<ReadyWindow>empty();
            currentness.end(workspaceId, itemId, stale);
            if (!reviewStarts.enabled()) return Optional.<ReadyWindow>empty();
            return window(recorded);
        });
        window.ifPresent(ready -> edge(workspaceId, itemId, ready, claim));
    }

    private record ReadyWindow(ItemKind kind, List<ReviewOccasions.Open> occasions) {}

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
        var window = windows.offered(kind, events.ready(recorded.workspaceId(), recorded.itemId()), recorded.eventId());
        if (window.isEmpty()) return Optional.empty();
        if (!windows.joins(kind, event.name())) return Optional.of(new ReadyWindow(kind, window));
        var newest = window.getLast();
        if (OccasionSettlement.keeps(newest.reason())) return Optional.of(new ReadyWindow(kind, window));
        // Occasions that wait for people already reached a readiness edge. They join selection but keep their reason
        // if a newer occasion opens a quiet window.
        var joining = window.stream()
                .filter(waiting -> !OccasionSettlement.keeps(waiting.reason()))
                .toList();
        var closes = windows.windowCloses(kind, joining);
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
    private void edge(long workspaceId, long itemId, ReadyWindow ready, ReviewRequest.OccasionClaim claim) {
        var window = ready.occasions();
        replacement.replaceMoved(workspaceId, itemId);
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
                    .claim(claim)
                    .practiceIds(List.of())
                    .occasions(window.stream().map(ReviewOccasions.Open::name).collect(Collectors.toSet()))
                    .coalesced(window.stream()
                            .map(ReviewOccasions.Open::id)
                            .filter(id -> !id.equals(newest.id()))
                            .collect(Collectors.toSet()))
                    .build());
            // A recorded or replayed review has decided its own window. An older occasion that it did not
            // coalesce stays open, and the ledger offers it again.
            return;
        } catch (MaintenanceInProgressException paused) {
            // The migration began after the claim. Leave the occasion open for the next pass.
            return;
        } catch (EntityNotFoundException missing) {
            boolean withdrawn = transactions.write(() -> {
                lockWorkspace(workspaceId);
                if (!transactions.lockItemIfPresent(workspaceId, itemId)) return true;
                if (!events.owns(workspaceId, itemId, claim)) return true;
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
            transactions.lockItem(workspaceId, itemId);
            if (!events.owns(workspaceId, itemId, claim)) return;
            var ids = window.stream().map(ReviewOccasions.Open::id).collect(Collectors.toSet());
            // Another offer of the item may have decided some of these occasions since the window was read.
            var open = events.ready(workspaceId, itemId).stream()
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
                    clock.instant().plus(windows.quietWindow(ready.kind())));
        });
    }

    private record Settlement(
            OccasionSettlement.Outcome outcome, @Nullable ReviewRequestReason reason) {}

    /** The outcome of a refused request. A fault leaves the request for another attempt. */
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
            // Nothing is decided: the occasion stays pending.
            case PRACTICES_CHANGED, ERASURE_RUNNING -> throw refusal;
            case SCAN_ACTIVE, REF_UNSUPPORTED, VERSION_CHANGED ->
                throw new IllegalStateException("An item review cannot compete with a scan", refusal);
            case TRIAL_ACTIVE -> throw new IllegalStateException("Only a trial counts the active trials", refusal);
            case REQUESTER_QUOTA_EXHAUSTED ->
                throw new IllegalStateException("Only a board request counts its requester's quota so", refusal);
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
            List<ReviewOccasions.Open> open,
            UUID newest,
            Settlement settlement,
            Instant holdUntil) {
        List<ReviewOccasions.Open> held = new ArrayList<>();
        ReviewRequestReason holdReason = null;
        var committed = settlement.outcome() == OccasionSettlement.Outcome.ITEM_UNAVAILABLE
                ? reviewRows.findCommittedEventIds(
                        workspaceId,
                        itemId,
                        open.stream().map(ReviewOccasions.Open::id).toList())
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

    void on(ItemSourceObserved observed, ReviewRequest.OccasionClaim claim) {
        var stale = currentness.stale(observed.workspaceId(), observed.itemId());
        transactions.run(() -> {
            lockWorkspace(observed.workspaceId());
            if (!transactions.lockItemIfPresent(observed.workspaceId(), observed.itemId())
                    || !events.owns(observed.workspaceId(), observed.itemId(), claim)) return;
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
