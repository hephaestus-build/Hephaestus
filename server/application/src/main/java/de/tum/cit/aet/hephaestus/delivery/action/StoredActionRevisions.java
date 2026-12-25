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

@Service
@RequiredArgsConstructor
class StoredActionRevisions implements ActionRevisions {
    /**
     * The kinds that can be wanted again. An adapter of another kind does not look for the earlier write first
     * ({@link ActionAttempt#lookFirst()}), so a second revision of it could write twice.
     */
    static final Set<ActionKind> AGAIN =
            Set.of(ActionKind.SLACK_POST, ActionKind.SLACK_NOTICE, ActionKind.MENTOR_EFFECT);

    private final ActionStore store;

    @Override
    @Transactional
    public Optional<UUID> enqueueAgain(ActionRequest request, Duration delay, Set<ActionState> ended) {
        if (!AGAIN.contains(request.kind()))
            throw new IllegalArgumentException(request.kind() + " actions are wanted once");
        return store.insertOrReopen(request, delay, ended);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockByKeys(long workspaceId, Collection<String> keys) {
        store.lockByKeys(workspaceId, keys);
    }
}
