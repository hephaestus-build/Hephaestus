package de.tum.cit.aet.hephaestus.delivery.action;

import java.time.Duration;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Sends an effect again whose action may have ended. {@link AgentActions} enqueues an effect that is wanted once. */
@Service
@RequiredArgsConstructor
public class ActionRevisions {
    private final ActionStore store;

    /**
     * Enqueues an effect whose key may already have an action that ended: that action starts a new revision, due after
     * {@code delay}. The new revision keeps what was seen at the provider, so it looks for an earlier write before it
     * writes. A live action, and one that ended in another state than {@code ended}, stays as it is.
     *
     * @param ended the ends after which the effect is wanted again
     * @return the action, or empty when the key keeps the action that it has
     */
    @Transactional
    public Optional<UUID> enqueueAgain(ActionRequest request, Duration delay, Set<ActionState> ended) {
        return store.insertOrReopen(request, delay, ended);
    }

    /** Locks the actions under these keys, so a caller that enqueues them again takes them before its other locks. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockByKeys(long workspaceId, Collection<String> keys) {
        store.lockByKeys(workspaceId, keys);
    }
}
