package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Queues a failed event again. The event kept its payload, so a replay needs no broker and no retention window: the
 * consumer claims it at the head of its scope, and its handler skips the steps that it committed before.
 */
@Service
@ConditionalOnServerRole
public class FailedEventReplayService {

    private final ProviderEventStore store;

    public FailedEventReplayService(ProviderEventStore store) {
        this.store = store;
    }

    @Transactional
    public FailedEventDTO replayWorkspace(Long workspaceId, Long id, Long actorId) {
        return store.replay(workspaceId, id, actorId)
                .map(FailedEventDTO::from)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
