package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRevisions;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScope;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.platform.persistence.TimeOrderedIds;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.work.contract.Evidence;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/**
 * The sends of each feedback to its work, as actions in the outbox. Posts and edits to the same target share an
 * execution lane. A feedback owns the actions whose idempotency keys name it. Each caller holds the feedback row lock.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackSendQueue {
    /** The attempts of one send. A send whose write may have reached the provider reads back on each. */
    public static final int MAX_ATTEMPTS = 8;

    /** The payload field that a send has only when it writes a copy. A send without it can only read or remove one. */
    public static final String COPY_LANE = "copyLane";

    private static final String PREFIX = "feedback:";

    private final AgentActions actions;
    private final ActionRevisions revisions;
    private final ObjectMapper mapper;
    private final FeedbackRepository feedback;
    private final FeedbackCopyRepository copies;
    private final CommentWishes wishes;
    private final FeedbackVisibilityService visibility;
    private final Evidence evidence;
    private final FeedbackBasisRepository basis;
    private final WorkCopyGenerationRepository generations;

    /** The newest send of a feedback, if it has one. */
    @Transactional
    public Optional<FeedbackSend> current(long workspaceId, UUID feedbackId) {
        return actions.newestWithKeyPrefix(workspaceId, ownerPrefix(feedbackId))
                .map(action -> FeedbackSend.of(feedbackId, workspaceId, action));
    }

    /**
     * {@link #current} for a caller that may replace the send. A send that waits cannot start until the caller's
     * transaction ends, so what the caller decides on this read still holds when it queues the next send.
     */
    Optional<FeedbackSend> holdCurrent(long workspaceId, UUID feedbackId) {
        // The read comes after the lock, because it has to see an attempt that took the send before.
        revisions.lockLiveByKeyPrefix(workspaceId, ownerPrefix(feedbackId));
        return actions.newestWithKeyPrefix(workspaceId, ownerPrefix(feedbackId))
                .map(action -> FeedbackSend.of(feedbackId, workspaceId, action));
    }

    /**
     * The newest send that is no retraction, among those that were queued before this time of the database's clock, or
     * among all of them without a time.
     */
    @Transactional
    public Optional<FeedbackSend> currentWithoutRetraction(
            long workspaceId, UUID feedbackId, @Nullable Instant before) {
        return actions.newestWithKeyPrefixExcept(
                        workspaceId, ownerPrefix(feedbackId), ":" + FeedbackSendAction.RETRACT.name(), before)
                .map(action -> FeedbackSend.of(feedbackId, workspaceId, action));
    }

    /** {@link #current} of many pieces of feedback in one read; a piece without a send has no entry. */
    @Transactional
    public Map<UUID, FeedbackSend> current(long workspaceId, Collection<UUID> feedbackIds) {
        if (feedbackIds.isEmpty()) return Map.of();
        var prefixes = feedbackIds.stream().map(FeedbackSendQueue::ownerPrefix).toList();
        return actions.newestWithKeyPrefixes(workspaceId, prefixes).stream()
                .map(action -> FeedbackSend.of(feedbackOf(action.idempotencyKey()), workspaceId, action))
                .collect(Collectors.toMap(FeedbackSend::getFeedbackId, Function.identity()));
    }

    /**
     * Queues a send, or with {@link FeedbackSendState#DONE} only withdraws the sends that have not started. A new send
     * replaces one that has not started. While a send runs, it is refused: the running send decides, as it ends, what
     * follows it ({@link #follow}).
     */
    @Transactional
    public void queue(Feedback row, FeedbackSendAction action, FeedbackSendState state) {
        if (state == FeedbackSendState.DONE) {
            actions.withdrawWithKeyPrefix(row.getWorkspaceId(), ownerPrefix(row.getId()));
            return;
        }
        enqueue(row, action, null, workTarget(row));
    }

    /**
     * Queues the send that a review's seal makes on its own. Its first write starts by {@code deadline} or never: the
     * outbox records the expiry and withholds the copies. An action held for restore reconciliation uses {@code RESTORE_HELD}.
     */
    @Transactional
    public void queueBySeal(Feedback row, Instant deadline) {
        enqueue(row, FeedbackSendAction.POST, deadline, workTarget(row));
    }

    /**
     * Queues another try to take back the comments that rest on a result marked as incorrect. It leaves the other
     * comments alone. The caller holds the lock of the feedback and found no send that waits or runs.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void queueMarkRemoval(Feedback row) {
        next(row, FeedbackSendAction.RETRACT, null, Optional.empty(), true);
    }

    private static FeedbackSendAction posting(
            Feedback row, FeedbackSendAction action, Collection<FeedbackCopy> children) {
        if (action != FeedbackSendAction.POST) return action;
        if (row.getComposition().path("adopted").asBoolean(false)) {
            // A recheck reads only the started write, even if a mark removal planned another copy meanwhile.
            for (var copy : children) {
                if (copy.getState() == FeedbackCopyState.WRITE_STARTED)
                    return copy.located() ? FeedbackSendAction.EDIT : FeedbackSendAction.POST;
            }
            boolean deleted = false;
            for (var copy : children) {
                if (copy.getState() != FeedbackCopyState.PLANNED) continue;
                if (copy.located()) return FeedbackSendAction.EDIT;
                if (copy.getObservedMarker() != null && copy.getEditedRef() == null) deleted = true;
            }
            return deleted ? FeedbackSendAction.POST : FeedbackSendAction.EDIT;
        }
        return row.getComposition().hasNonNull("editOf") ? FeedbackSendAction.EDIT : action;
    }

    /**
     * Queues the send of copies that a removed mark planned, for the work that was read before they changed. It takes
     * the place of a send that waits, because a send marks its copies when it is queued.
     */
    void queueForMarkRestoration(Feedback row, FeedbackSendAction action, String target, @Nullable Instant deadline) {
        enqueue(row, action, deadline, Optional.of(target));
    }

    /**
     * Whether a later send took the lane of this send before its first write. The generation of the lane stays locked
     * until the caller's transaction ends, so no later send can take the lane while the caller admits a write.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean overtaken(long workspaceId, ActionAttempt send) {
        var lane = send.payload().path("copyLane");
        return lane.isString()
                && !send.writeStarted()
                && !actions.writeStarted(workspaceId, send)
                && generations.superseded(
                        workspaceId,
                        lane.asString(),
                        send.payload().path("copyGeneration").asInt());
    }

    /**
     * Whether newer feedback took a later generation of the lane that the copies of {@code row} have. A send of a
     * newer review holds the lane until it commits, so this waits for the lane first and then sees its copies (G26).
     * Copies that were withheld before their first queue have no lane, so newer feedback does not show for them.
     */
    public boolean superseded(Feedback row) {
        long workspaceId = row.getWorkspaceId();
        var lanes = new TreeSet<String>();
        for (var copy : copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, row.getId())) {
            String marker = copy.getWriteMarker();
            if (marker == null) continue;
            String lane = DeliveryKeys.workMarkerOf(marker)
                    .map(DeliveryKeys.WorkMarker::lane)
                    .orElse(null);
            if (lane != null) lanes.add(lane);
        }
        lanes.forEach(lane -> generations.lockLane(workspaceId, lane));
        return feedback.findSuperseding(workspaceId, row.getId(), row.getDeveloperId())
                .isPresent();
    }

    Optional<String> workTarget(Feedback row) {
        Long itemId = row.getItemId();
        return itemId == null
                ? Optional.empty()
                : evidence.work(row.getWorkspaceId(), itemId).map(Evidence.Work::target);
    }

    private void enqueue(Feedback row, FeedbackSendAction action, @Nullable Instant deadline, Optional<String> target) {
        var send = holdCurrent(row.getWorkspaceId(), row.getId());
        if (send.filter(s -> s.getState() == FeedbackSendState.SENDING
                        || (action == FeedbackSendAction.RETRACT
                                && s.getAction() == FeedbackSendAction.POST
                                && s.getState() != FeedbackSendState.DONE))
                .isPresent())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The existing send must settle first.");
        next(row, action, deadline, target, false);
    }

    /** Queues the next send when its predecessor ends. Returns false if a new post has lost its target. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean follow(Feedback row, FeedbackSendAction action) {
        var target = workTarget(row);
        if (action == FeedbackSendAction.POST && target.isEmpty()) return false;
        next(row, action, null, target, false);
        return true;
    }

    /** A correction can have waited through a restore or a new receipt of the same comment. */
    public void selectCorrections(Feedback row) {
        wishes.selectCorrections(row, visibility.withdrawn(row.getWorkspaceId(), row.getId()));
    }

    private void next(
            Feedback row,
            FeedbackSendAction requested,
            @Nullable Instant deadline,
            Optional<String> target,
            boolean onlyMarked) {
        long workspaceId = row.getWorkspaceId();
        UUID feedbackId = row.getId();
        var children = copies.lockByFeedbackId(workspaceId, feedbackId);
        var action = posting(row, requested, children);
        String ownerPrefix = ownerPrefix(feedbackId);
        String outboxLane = action == FeedbackSendAction.RETRACT || action == FeedbackSendAction.READBACK
                ? lane(feedbackId)
                : target.map(value -> workLane(workspaceId, value)).orElseGet(() -> lane(feedbackId));
        if (action == FeedbackSendAction.RETRACT) selectCorrections(row);
        actions.withdrawWithKeyPrefix(workspaceId, ownerPrefix);
        var payload = mapper.createObjectNode().put("feedbackId", feedbackId.toString());
        if (onlyMarked) MarkRemovalScope.write(payload);
        boolean writesCopy = (action == FeedbackSendAction.POST || action == FeedbackSendAction.EDIT)
                && children.stream().noneMatch(copy -> copy.getState() == FeedbackCopyState.WRITE_STARTED);
        if (!writesCopy) {
            if (action == FeedbackSendAction.POST || action == FeedbackSendAction.EDIT)
                actions.unresolvedWithKeyPrefix(workspaceId, ownerPrefix)
                        .ifPresent(id -> payload.put("reconciles", id.toString()));
            if (action == FeedbackSendAction.RETRACT)
                actions.unresolvedWithKeyPrefix(workspaceId, ownerPrefix)
                        .ifPresent(id -> payload.put("waitsForProofOf", id.toString()));
            String idempotencyKey = ownerPrefix + TimeOrderedIds.next() + ":" + action.name();
            actions.enqueue(ActionRequest.keyedByIdempotency(
                    kindOf(action),
                    workspaceId,
                    outboxLane,
                    idempotencyKey,
                    payload,
                    new ActionRequest.Options(
                            row.getDeveloperId(), MAX_ATTEMPTS, deadline, null, restoreScope(row, action))));
            return;
        }
        String providerTarget =
                target.orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "The work is unavailable."));
        var delivery = new WorkCopyDelivery(workspaceId, providerTarget, row.getDeveloperId());
        String copyLane = delivery.lane();
        int generation = generations.next(workspaceId, row.getDeveloperId(), copyLane);
        String key = delivery.key(action, basis.findProblemIds(workspaceId, feedbackId), generation);
        for (var copy : children) {
            if (copy.getState() != FeedbackCopyState.PLANNED) continue;
            copies.mark(copy, DeliveryKeys.workMarker(copyLane, generation, key, WorkCopyDelivery.part(copy)));
        }
        payload.put(COPY_LANE, copyLane).put("copyGeneration", generation);
        actions.enqueue(new ActionRequest(
                kindOf(action),
                workspaceId,
                outboxLane,
                ownerPrefix + copyLane + ":w" + generation + ":" + action.name(),
                key,
                payload,
                row.getDeveloperId(),
                MAX_ATTEMPTS,
                deadline,
                null,
                restoreScope(row, action)));
    }

    private RestoreScope restoreScope(Feedback row, FeedbackSendAction action) {
        if (action == FeedbackSendAction.EDIT || action == FeedbackSendAction.RETRACT)
            return RestoreScope.NotNeeded.INSTANCE;

        Long item = row.getItemId();
        // An unresolved target uses a local key and the epoch, so no provider read can satisfy its check.
        if (item == null) return new RestoreScope.Target("feedback:" + row.getId(), Instant.EPOCH);
        return evidence.work(row.getWorkspaceId(), item)
                .map(work -> new RestoreScope.Target(
                        work.target(), Objects.requireNonNullElse(work.createdAt(), Instant.EPOCH)))
                .orElseGet(() -> new RestoreScope.Target("item:" + item, Instant.EPOCH));
    }

    /** The kind of action that carries out a send. */
    public static ActionKind kindOf(FeedbackSendAction action) {
        return switch (action) {
            case POST, READBACK -> ActionKind.DELIVER_FEEDBACK;
            case EDIT -> ActionKind.EDIT_FEEDBACK;
            case RETRACT -> ActionKind.RETRACT_FEEDBACK;
        };
    }

    /** The feedback's lane for corrections, provider reads, and sends whose target is unavailable. */
    static String lane(UUID feedbackId) {
        return PREFIX + feedbackId;
    }

    /** The lane of every comment on one piece of work: a comment waits there for an earlier one that is unproven. */
    static String workLane(long workspaceId, String providerTarget) {
        return "work-target:" + workspaceId + ":" + providerTarget;
    }

    /** The start of the idempotency key of every send of one feedback. */
    public static String ownerPrefix(UUID feedbackId) {
        return lane(feedbackId) + ":";
    }

    /** Reads the action suffix of a feedback send key, including keys made before delivery generations. */
    public static FeedbackSendAction actionOf(String idempotencyKey) {
        return FeedbackSendAction.valueOf(idempotencyKey.substring(idempotencyKey.lastIndexOf(':') + 1));
    }

    public static UUID feedbackOf(String idempotencyKey) {
        return UUID.fromString(idempotencyKey.substring(PREFIX.length(), PREFIX.length() + 36));
    }

    /**
     * Queues the existing readback of a write whose visibility stayed unknown after its send settled. The claimed
     * attempt still holds the started copy, so the send only reads back and never creates a provider copy; planned
     * siblings are withheld as unconfirmed. The readback is a new send, with its own bounded attempts.
     * A withdrawal still needs that readback: a found copy can then be retracted, while an absent one keeps its fence.
     * A settled retraction counts too: it corrects only posted copies and never reads a started one back.
     * The caller holds the feedback row lock.
     *
     * @return the change for the configuration audit trail, which a person's request records in the same transaction
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ConfigAuditEntry recheck(Feedback row) {
        long workspaceId = row.getWorkspaceId();
        UUID feedbackId = row.getId();
        // A send that ended long ago may be gone (the outbox keeps ended actions for 30 days): the copies decide.
        var send = actions.newestWithKeyPrefix(workspaceId, ownerPrefix(feedbackId))
                .map(action -> FeedbackSend.of(feedbackId, workspaceId, action));
        var children = copies.lockByFeedbackId(workspaceId, feedbackId);
        int unknown =
                (int) children.stream().filter(FeedbackCopy::visibilityUnknown).count();
        if (row.getDestination() != FeedbackDestination.ON_WORK
                || unknown == 0
                || send.filter(s -> s.getState() != FeedbackSendState.DONE && !awaitingWriteProof(s))
                        .isPresent())
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "No copy of this feedback has unknown visibility to recheck.");
        boolean withdrawn = visibility.withdrawn(workspaceId, feedbackId);
        var prior = send.map(FeedbackSend::getAction).orElse(FeedbackSendAction.POST);
        int attempts = send.map(FeedbackSend::getAttempts).orElse(0);
        var action = posting(row, FeedbackSendAction.POST, children);
        enqueue(row, action, null, workTarget(row));
        return ConfigAuditEntry.updated(
                ConfigAuditEntityType.FEEDBACK_DELIVERY_RECHECK,
                feedbackId,
                workspaceId,
                new FeedbackDeliveryRecheckSnapshot(
                        prior,
                        send.map(FeedbackSend::getState).orElse(FeedbackSendState.DONE),
                        attempts,
                        unknown,
                        withdrawn),
                new FeedbackDeliveryRecheckSnapshot(action, FeedbackSendState.PENDING, 0, unknown, withdrawn));
    }

    /** A pending correction can be replaced by a readback when its own write is uncertain. */
    boolean awaitingWriteProof(FeedbackSend send) {
        return send.getState() == FeedbackSendState.PENDING
                && (send.getAction() == FeedbackSendAction.RETRACT || send.getAction() == FeedbackSendAction.READBACK)
                && actions.unresolvedWithKeyPrefix(send.getWorkspaceId(), ownerPrefix(send.getFeedbackId()))
                        .isPresent();
    }
}
