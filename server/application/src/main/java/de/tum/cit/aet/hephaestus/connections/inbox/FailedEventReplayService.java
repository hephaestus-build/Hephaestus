package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AdminAction;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import org.jspecify.annotations.Nullable;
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
    private final AuditLog audit;

    public FailedEventReplayService(ProviderEventStore store, AuditLog audit) {
        this.store = store;
        this.audit = audit;
    }

    @Transactional
    public FailedEventDTO replayWorkspace(Long workspaceId, Long id, Long actorId) {
        return replay(workspaceId, id, actorId);
    }

    @Transactional
    @WorkspaceAgnostic("Instance replay selects only unassigned installation rows, never workspace data")
    public FailedEventDTO replayInstallation(Long id, Long actorId) {
        FailedEventDTO replayed = replay(null, id, actorId);
        if (!audit.adminAction(new AdminAction.EventReplayed(actorId, id))) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The replay could not be recorded.");
        }
        return replayed;
    }

    private FailedEventDTO replay(@Nullable Long workspaceId, long id, long actorId) {
        return store.replay(workspaceId, id, actorId)
                .map(FailedEventDTO::from)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
