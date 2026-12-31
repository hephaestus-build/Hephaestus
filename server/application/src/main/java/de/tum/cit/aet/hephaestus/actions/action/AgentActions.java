package de.tum.cit.aet.hephaestus.actions.action;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** Enqueues effects on the outside world. The executor carries them out after the caller's transaction commits. */
@Service
@RequiredArgsConstructor
public class AgentActions {
    private final ActionStore store;
    private final ActionUncertainty uncertainty;
    private final ActionRestoreWrites restoreWrites;

    /**
     * Enqueues the effect in the caller's transaction, if there is one, so it exists exactly when the caller's change
     * commits. The same idempotency key returns the action already enqueued and changes nothing.
     *
     * @throws IllegalStateException when the action under the key was withdrawn and still runs ({@link #withdraw})
     */
    @Transactional
    public UUID enqueue(ActionRequest request) {
        return store.enqueue(request);
    }

    /** Erases live and ended actions addressed to this exact provider identity in the workspace. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int eraseRecipient(long workspaceId, PersonIdentity recipient) {
        return store.eraseRecipient(workspaceId, recipient);
    }

    /** Erases a disconnected integration's live and ended effects in the caller's workspace transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int eraseKinds(long workspaceId, Collection<ActionKind> kinds) {
        return store.eraseKinds(workspaceId, kinds);
    }

    /** Erases every live and ended effect of a removed workspace in the caller's transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int eraseWorkspace(long workspaceId) {
        return store.eraseWorkspace(workspaceId);
    }

    /**
     * Removes terminal outcomes after their domain source has been erased. Live actions still settle, and a removal
     * keeps its outcome. The caller locks the keys first ({@link ActionRevisions#lockByKeys}).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void forgetEnded(long workspaceId, Collection<String> keys) {
        store.forgetEnded(workspaceId, keys);
    }

    @Transactional(readOnly = true)
    public Optional<Long> subjectAccount(long workspaceId, UUID id) {
        return store.subjectAccount(workspaceId, id);
    }

    /** The account of the newest action in this lane that names one. */
    @Transactional(readOnly = true)
    public Optional<Long> newestSubjectInLane(long workspaceId, String laneKey) {
        return store.newestSubjectInLane(workspaceId, laneKey);
    }

    /** Whether an action in this lane is done whose key has {@code keyPart}. */
    @Transactional(readOnly = true)
    public boolean existsDoneInLane(long workspaceId, String laneKey, String keyPart) {
        return store.existsDoneInLane(workspaceId, laneKey, keyPart);
    }

    /** The lease epoch of one action, which each claim raises: a domain proof names the claim that it serves. */
    @Transactional(readOnly = true)
    public Optional<Long> leaseEpoch(long workspaceId, UUID actionId) {
        return store.leaseEpoch(workspaceId, actionId);
    }

    /** The actions of a workspace under these keys, by key. */
    @Transactional(readOnly = true)
    public Map<String, LaneAction> byKeys(long workspaceId, Collection<String> idempotencyKeys) {
        return store.byKeys(workspaceId, idempotencyKeys);
    }

    /**
     * Whether an attempt still holds its action, for a domain write that the attempt makes in its own transaction. A
     * write that names a lease that moved on must not change anything.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holds(ActionAttempt attempt) {
        return store.holds(attempt.id(), attempt.epoch());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean writeStarted(long workspaceId, ActionAttempt attempt) {
        return store.writeStarted(workspaceId, attempt.id(), attempt.epoch());
    }

    /** The newest action of one owner, when multiple owners share an execution lane. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<LaneAction> newestWithKeyPrefix(long workspaceId, String prefix) {
        return store.newestWithKeyPrefix(workspaceId, prefix);
    }

    /** The newest action of the kind about this person whose key ends with {@code suffix}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<LaneAction> newestOfAccount(long workspaceId, long account, ActionKind kind, String suffix) {
        return store.newestOfAccount(workspaceId, account, kind, suffix);
    }

    /**
     * Holds a name in the workspace until the transaction ends, also when no action has it yet. So of two callers, the
     * second sees what the first did.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockName(long workspaceId, String name) {
        store.lockName(workspaceId, name);
    }

    /**
     * {@link #newestWithKeyPrefix} among the actions whose key does not end with {@code suffix}, and that were created
     * before this time of the database's clock if there is one.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<LaneAction> newestWithKeyPrefixExcept(
            long workspaceId, String prefix, String suffix, @Nullable Instant before) {
        return store.newestWithKeyPrefixExcept(workspaceId, prefix, suffix, before);
    }

    /** {@link #newestWithKeyPrefix} of many owners in one read. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<LaneAction> newestWithKeyPrefixes(long workspaceId, Collection<String> prefixes) {
        return store.newestWithKeyPrefixes(workspaceId, prefixes);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> unresolvedWithKeyPrefix(long workspaceId, String prefix) {
        return uncertainty.unresolvedWithKeyPrefix(workspaceId, prefix);
    }

    /** The delivery key of the action, which the copies it planned carry in their stored markers. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> deliveryKey(long workspaceId, UUID id) {
        return uncertainty.deliveryKey(workspaceId, id);
    }

    /** What the action was asked to send, as JSON, so that its owner can look for it at the provider. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> payload(long workspaceId, UUID id) {
        return uncertainty.payload(workspaceId, id);
    }

    /** Records proof or an explicit reconciliation without changing the original outcome. */
    @Transactional
    public boolean resolveUncertainty(long workspaceId, UUID id, UncertaintyResolution resolution) {
        return uncertainty.resolveUncertainty(workspaceId, id, resolution);
    }

    /**
     * Ends the hold of every unresolved write whose idempotency key starts with one of these prefixes. The caller
     * deletes their owners in the same transaction, so no later check can prove these writes.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int resolveErased(long workspaceId, Collection<String> prefixes) {
        return uncertainty.resolveErased(workspaceId, prefixes);
    }

    /**
     * Moves every action of an unclaimed account to the account that claims it. A pending action still runs, a started
     * write keeps the proof that it may have reached its provider, and an ended action keeps its history. The rows are
     * locked in id order before they move, the order in which the restore barrier locks them, so those two never wait for
     * each other in a cycle.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void absorbAccount(long claimedAccountId, long unclaimedAccountId) {
        store.absorbAccount(claimedAccountId, unclaimedAccountId);
    }

    public record RestoreCopy(
            String laneKey,
            String idempotencyKey,
            ActionState state,
            boolean started,
            @Nullable JsonNode payload) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<RestoreCopy> lockCopyForRestore(long workspaceId, UUID id, long accountId) {
        return restoreWrites.lockCopyForRestore(workspaceId, id, accountId);
    }

    /** Called under the original copy's action lock while a replacement is queued. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean replaceUnstartedCopy(long workspaceId, UUID id) {
        return restoreWrites.replaceUnstartedCopy(workspaceId, id);
    }

    /**
     * Withdraws the lane's actions in the caller's transaction. One that waits ends now, and its adapter is not told. One
     * whose attempt runs without a mark does not start its write: it ends when the attempt reports, and its adapter
     * learns of that end. One with a mark goes on, because only the provider can take back what may be there.
     *
     * <p>A request under the key of an action that still stops is not taken: {@link #enqueue} throws, and {@link
     * ActionRevisions#enqueueAgain} returns empty.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Withdrawal withdraw(long workspaceId, String laneKey) {
        return store.withdraw(workspaceId, laneKey);
    }

    /** {@link #withdraw} for the actions of one owner, when multiple owners share an execution lane. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Withdrawal withdrawWithKeyPrefix(long workspaceId, String prefix) {
        return store.withdrawWithKeyPrefix(workspaceId, prefix);
    }
}
