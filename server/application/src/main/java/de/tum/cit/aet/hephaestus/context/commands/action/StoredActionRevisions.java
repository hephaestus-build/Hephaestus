package de.tum.cit.aet.hephaestus.context.commands.action;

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
    private final ActionStore store;

    @Override
    @Transactional
    public Optional<UUID> enqueueAgain(ActionRequest request, Duration delay, Set<ActionState> ended) {
        if (!request.kind().canBeWantedAgain())
            throw new IllegalArgumentException(request.kind() + " actions are wanted once");
        return store.insertOrReopen(request, delay, ended);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockByKeys(long workspaceId, Collection<String> keys) {
        store.lockByKeys(workspaceId, keys);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockLiveByKeyPrefix(long workspaceId, String prefix) {
        store.lockLiveByKeyPrefix(workspaceId, prefix);
    }
}
