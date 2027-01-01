package de.tum.cit.aet.hephaestus.context.entities.items.scm.common;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositoryLimits;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.context.sync.WorkReadTarget;
import java.util.Optional;

/** Reads the repository source of the current capture, delivery or job. */
public final class ScmReadTarget {
    private ScmReadTarget() {}

    public static Optional<ActiveConnection> active(ActiveConnections sources, long workspaceId, IntegrationKind kind) {
        Long target = WorkReadTarget.connectionId(workspaceId);
        if (target == null) return sources.findActive(workspaceId, kind);
        var source = sources.findActive(workspaceId, target).filter(active -> kind.equals(active.kind()));
        source.ifPresent(active -> SyncRunFence.requireSource(workspaceId, active.fencingToken()));
        return source;
    }

    public static Optional<Long> serverId(RepositorySources sources, long workspaceId, IntegrationKind kind) {
        Long target = WorkReadTarget.connectionId(workspaceId);
        return target == null
                ? sources.serverId(workspaceId, kind.path())
                : Optional.ofNullable(sources.serverIds(workspaceId).get(target));
    }

    public static Optional<RateLimitSnapshot> limit(RepositoryLimits calls, long workspaceId) {
        Long target = WorkReadTarget.connectionId(workspaceId);
        return target == null ? calls.limitOf(workspaceId) : calls.limitOf(workspaceId, target);
    }
}
