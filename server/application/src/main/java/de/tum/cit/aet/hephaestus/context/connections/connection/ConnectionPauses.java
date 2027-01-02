package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.MemberLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * An admin holds a connection and lets it go on. The connection stays active and keeps its credential and its data.
 * Provider events that arrive meanwhile wait in the inbox, and the resume asks for a sync of what the pause missed.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConnectionPauses {
    private final WorkspaceLocks workspaces;
    private final MemberLocks members;
    private final ConnectionRepository connections;
    private final ConnectionChangeLogWriter history;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @Transactional
    public void pause(long workspaceId, long id, long accountId) {
        var connection = lock(workspaceId, id, accountId);
        if (connection.isPaused()) return;
        connection.pause(clock.instant().truncatedTo(ChronoUnit.MICROS), accountId);
        record(connection, "PAUSE", accountId);
    }

    @Transactional
    public void resume(long workspaceId, long id, long accountId) {
        var connection = lock(workspaceId, id, accountId);
        if (!connection.isPaused()) return;
        connection.resume();
        record(connection, "RESUME", accountId);
        events.publishEvent(connection.accessRestored(false, clock.instant()));
    }

    private Connection lock(long workspaceId, long id, long accountId) {
        if (workspaces.lockActive(workspaceId).isEmpty()) throw new EntityNotFoundException("Workspace", workspaceId);
        var connection = connections
                .lockForSettings(workspaceId, id)
                .orElseThrow(() -> new EntityNotFoundException("Connection", id));
        ConnectionAdminService.requireAdmin(members.holdAdmin(workspaceId, accountId));
        if (connection.getState() != ConnectionState.ACTIVE)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This connection ended. Connect it again first.");
        return connection;
    }

    private void record(Connection connection, String event, long accountId) {
        history.record(
                connection,
                ConnectionState.ACTIVE,
                ConnectionState.ACTIVE,
                Cause.byAccount(
                        event,
                        "ADMIN",
                        accountId,
                        event.toLowerCase(Locale.ROOT) + "-" + connection.getId() + "-" + UUID.randomUUID(),
                        null));
    }
}
