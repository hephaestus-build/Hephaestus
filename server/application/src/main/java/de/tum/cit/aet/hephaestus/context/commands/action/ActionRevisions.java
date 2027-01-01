package de.tum.cit.aet.hephaestus.context.commands.action;

import java.time.Duration;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Sends an effect again whose action may have ended. {@link AgentActions} enqueues an effect that is wanted once. */
public interface ActionRevisions {
    /**
     * Enqueues an effect whose key may already have an action that ended: that action starts a new revision, due after
     * {@code delay}. The new revision keeps what was seen at the provider, so it looks for an earlier write before it
     * writes. A live action, also a withdrawn one that still runs, and one that ended in another state than
     * {@code ended}, stays as it is.
     *
     * <p>Only a kind that {@link ActionKind#canBeWantedAgain()} takes a new revision.
     *
     * @param ended the ends after which the effect is wanted again
     * @return the action, or empty when the key keeps the action that it has
     */
    Optional<UUID> enqueueAgain(ActionRequest request, Duration delay, Set<ActionState> ended);

    /**
     * Locks the actions under these keys, so a caller decides by how they stand. It comes after the caller's locks of
     * the domain rows and needs the caller's transaction.
     */
    void lockByKeys(long workspaceId, Collection<String> keys);

    /**
     * {@link #lockByKeys} for the live actions of one owner, whose keys start with {@code prefix}. Until the caller's
     * transaction ends, no attempt takes one that waits, and none that runs ends.
     */
    void lockLiveByKeyPrefix(long workspaceId, String prefix);
}
