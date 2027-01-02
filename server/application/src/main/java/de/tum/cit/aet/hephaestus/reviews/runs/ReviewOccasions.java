package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventTiming;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventView;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationObservations;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewRequest;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
@OwnerScope.StoredOwnerOperation
public class ReviewOccasions {
    private final ReviewOccasionRepository repository;
    private final OwnerScope owners;
    private final ItemEventService facts;
    private @Nullable EvaluationObservations evaluation;
    private final Clock clock;
    private final ItemEventTiming properties;
    private final ReviewWindows windows;

    @Autowired(required = false)
    public void setEvaluationObservations(EvaluationObservations observer) {
        evaluation = observer;
    }

    public record View(ItemEventName name, @Nullable String itemVersion, ItemEventState state, Instant recordedAt) {}

    @Transactional(readOnly = true)
    public Optional<View> find(long workspaceId, UUID id) {
        owners.ofWorkspaceJob(workspaceId);
        return repository
                .find(workspaceId, id)
                .map(row -> new View(
                        new ItemEventName(row.getName()),
                        row.getItemVersion(),
                        ItemEventState.valueOf(row.getState()),
                        row.getRecordedAt()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean owns(long workspace, long item, ReviewRequest.OccasionClaim claim) {
        owners.ofWorkspaceJob(workspace);
        return repository
                .lockClaim(workspace, item, claim.id(), claim.token(), clock.instant())
                .isPresent();
    }

    @Transactional(readOnly = true)
    public boolean undated(long workspace, UUID id) {
        return facts.find(workspace, id)
                .map(row -> row.stop() == ItemEventView.Stop.TIME_UNKNOWN)
                .orElse(false);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean reviewed(long workspace, long item, String version) {
        owners.ofWorkspaceJob(workspace);
        return repository.reviewed(workspace, item, version);
    }

    public boolean pendingAt(long workspaceId, long itemId, String version) {
        // An account erasure can close the last review. Its transaction cannot also bind the workspace.
        var ids = facts.matching(workspaceId, itemId, version);
        return !ids.isEmpty() && repository.settled(workspaceId, itemId, ids.toArray(UUID[]::new)) < ids.size();
    }

    public void reportInvalidRecord(long workspaceId, long itemId, UUID id, ItemCaptureException invalid) {
        facts.reportInvalidRecord(workspaceId, itemId, id, invalid);
    }

    /** Re-read the event after the item lock. A late delivery can carry a completed version or a final stop. */
    public boolean record(ItemEventRecorded event) {
        long ws = event.workspaceId();
        var found = facts.find(ws, event.eventId());
        if (found.isEmpty() || found.orElseThrow().itemId() != event.itemId()) return false;
        owners.ofWorkspaceJob(ws);
        var fact = found.orElseThrow();
        Instant now = clock.instant();
        boolean changed = repository.record(ws, event.eventId(), fact, now) == 1;
        var stop = fact.stop();
        if (stop != null && !waitsForItsVersion(stop, fact)) {
            var outcome = switch (stop) {
                case DUPLICATE_VERSION -> OccasionSettlement.Outcome.DUPLICATE;
                case VERSION_MOVED -> OccasionSettlement.Outcome.REFUSED_NEWEST;
                case REMOVED -> OccasionSettlement.Outcome.ITEM_UNAVAILABLE;
                case NO_RECORD -> OccasionSettlement.Outcome.OCCASION_UNAVAILABLE;
                case ARRIVED_LATE, TIME_UNKNOWN -> OccasionSettlement.Outcome.EXPIRED;
            };
            var reason = switch (stop) {
                case VERSION_MOVED -> ReviewRequestReason.VERSION_SUPERSEDED;
                case REMOVED -> ReviewRequestReason.ITEM_GONE;
                default -> null;
            };
            var state = ItemEventState.valueOf(
                    repository.find(ws, event.eventId()).orElseThrow().getState());
            if (OccasionSettlement.next(state, OccasionSettlement.Role.NEWEST, outcome, reason)
                            .orElse(null)
                    instanceof OccasionSettlement.Next.Decide decision)
                changed = decide(ws, event.eventId(), state, decision.state(), decision.reason());
        } else if (changed && fact.itemVersion() != null) openTogether(ws, fact, now);
        var terminal = windows.terminalNames(fact.name().kind());
        if (!terminal.isEmpty()) {
            for (var early : repository.closed(ws, event.itemId(), terminal))
                decide(
                        ws,
                        early.getId(),
                        ItemEventState.valueOf(early.getState()),
                        ItemEventState.WITHHELD,
                        ReviewRequestReason.ITEM_CLOSED);
        }
        return changed;
    }

    /** A change without a time stays open for work whose current version decides whether it still counts. */
    private static boolean waitsForItsVersion(ItemEventView.Stop stop, ItemEventView fact) {
        return stop == ItemEventView.Stop.TIME_UNKNOWN
                && fact.itemVersion() != null
                && ProductItemQuery.hasWorkVersion(fact.name().kind().value());
    }

    /**
     * Work can commit several events of one change, such as a push and the edit of its head, each with its own
     * publication. The first publication opens the occasions of the others too, so that one window decides them all. Each
     * has a due time even if its own publication never arrives.
     */
    private void openTogether(long workspaceId, ItemEventView fact, Instant now) {
        var version = Objects.requireNonNull(fact.itemVersion());
        var ids = facts.matching(workspaceId, fact.itemId(), version).toArray(UUID[]::new);
        var cutoff = now.minus(properties.pendingLapseAfter());
        for (var id : repository.unopened(workspaceId, ids))
            facts.find(workspaceId, id)
                    .filter(other -> other.stop() == null)
                    .filter(other -> other.recordedAt().isAfter(cutoff))
                    .ifPresent(other -> repository.record(workspaceId, id, other, now));
    }

    /** The pinned occasions of the item that no review started and none withheld yet, oldest first. */
    @Transactional(readOnly = true)
    public List<Open> open(long workspaceId, long itemId) {
        owners.ofWorkspaceJob(workspaceId);
        return openRows(repository.findOpen(workspaceId, itemId));
    }

    /** Check the deadline under the item lock, even when a failed wake returns before the expiry pass. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Open> ready(long workspaceId, long itemId) {
        var cutoff = clock.instant().minus(properties.pendingLapseAfter());
        owners.ofWorkspaceJob(workspaceId);
        var open = openRows(repository.findOpen(workspaceId, itemId));
        for (var event : open) {
            if (event.recordedAt().isAfter(cutoff)) continue;
            var decision = (OccasionSettlement.Next.Decide) OccasionSettlement.next(
                            event.state(),
                            OccasionSettlement.Role.NEWEST,
                            OccasionSettlement.Outcome.EXPIRED,
                            event.reason())
                    .orElseThrow();
            decide(workspaceId, event.id(), event.state(), decision.state(), decision.reason());
        }
        return open.stream().filter(event -> event.recordedAt().isAfter(cutoff)).toList();
    }

    /** Binds the stored owner, then locks an occasion that the pass found due. The caller holds the item lock. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<ReviewOccasionRepository.DueRow> lockDue(long workspaceId, long itemId, UUID eventId) {
        owners.ofWorkspaceJob(workspaceId);
        return repository.lockDue(workspaceId, itemId, eventId);
    }

    /**
     * One offer decides the whole window of its event. The other held occasions of that window that are due by {@code dueBy}
     * wait one more quiet window, so they do not ask for the same decision again. An occasion outside the window, or
     * one held for longer, keeps its time. The caller holds the item lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void postponeWindow(long workspaceId, long itemId, ItemKind kind, UUID eventId, Instant dueBy) {
        owners.ofWorkspaceJob(workspaceId);
        var open = openRows(repository.findOpen(workspaceId, itemId));
        var window = windows.offered(kind, open, eventId);
        var others =
                window.stream().map(Open::id).filter(id -> !id.equals(eventId)).toList();
        if (!others.isEmpty())
            repository.postponeHeld(workspaceId, itemId, others, dueBy, dueBy.plus(windows.quietWindow(kind)));
    }

    /** The open occasions of this window, locked until the caller settles them. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Open> lockOpen(long workspaceId, long itemId, Collection<UUID> ids) {
        owners.ofWorkspaceJob(workspaceId);
        return openRows(repository.lockOpen(workspaceId, itemId, ids));
    }

    private static List<Open> openRows(List<ReviewOccasionRepository.OpenRow> rows) {
        return rows.stream()
                .map(row -> new Open(
                        row.getId(),
                        new ItemEventName(row.getName()),
                        row.getItemVersion(),
                        ItemEventState.valueOf(row.getState()),
                        row.getReason() == null ? null : ReviewRequestReason.valueOf(row.getReason()),
                        row.getRecordedAt(),
                        row.getDecidedAt()))
                .toList();
    }

    /**
     * An occasion that waits for its readiness edge.
     *
     * @param decidedAt when it began to wait for {@code reason}, or when it was recorded
     */
    public record Open(
            UUID id,
            ItemEventName name,
            String itemVersion,
            ItemEventState state,
            @Nullable ReviewRequestReason reason,
            Instant recordedAt,
            Instant decidedAt) {}

    /**
     * Holds the occasions as waiting for {@code reason} until {@code until}, when {@link ReviewOccasionPass} offers them
     * again. An occasion that already waits in the window keeps the moment it joined.
     */
    public void hold(long workspaceId, long itemId, List<Open> events, ReviewRequestReason reason, Instant until) {
        if (reason != ReviewRequestReason.QUIET_WINDOW && reason != ReviewRequestReason.REVIEW_IN_PROGRESS)
            throw new IllegalArgumentException("Only a quiet window or an earlier review holds an occasion");
        owners.ofWorkspaceJob(workspaceId);
        var ids = events.stream().map(Open::id).toList();
        if (repository.hold(workspaceId, itemId, ids, reason.name(), clock.instant(), until) != ids.size())
            throw new IllegalStateException("An occasion changed while its item was locked");
        if (evaluation != null) {
            for (Open event : events) {
                if (event.reason() != reason)
                    evaluation.record(new EvaluationObservations.Silence(workspaceId, event.id(), reason));
            }
        }
    }

    public boolean decide(
            long workspaceId,
            UUID eventId,
            ItemEventState from,
            ItemEventState to,
            @Nullable ReviewRequestReason reason) {
        owners.ofWorkspaceJob(workspaceId);
        if (from.isTerminal()) return false;
        if ((to == ItemEventState.WAITING || to == ItemEventState.WITHHELD || to == ItemEventState.EXPIRED)
                && reason == null) throw new IllegalArgumentException("Event decision requires a reason");
        Instant now = clock.instant();
        boolean decided = repository.decide(
                        workspaceId,
                        eventId,
                        new ReviewOccasionRepository.Decision(
                                from,
                                to,
                                reason,
                                now,
                                to == ItemEventState.WAITING ? now.plus(properties.pendingRetryAfter()) : null))
                == 1;
        if (decided && evaluation != null && reason != null && to != ItemEventState.STARTED)
            evaluation.record(new EvaluationObservations.Silence(workspaceId, eventId, reason));
        return decided;
    }
}
