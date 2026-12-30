package de.tum.cit.aet.hephaestus.work.scm.common;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.contract.RepositoryLimits;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.work.sync.WorkReadTarget;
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

    public static Optional<Long> providerId(RepositorySources sources, long workspaceId, IntegrationKind kind) {
        Long target = WorkReadTarget.connectionId(workspaceId);
        return target == null
                ? sources.providerId(workspaceId, kind.path())
                : Optional.ofNullable(sources.providerIds(workspaceId).get(target));
    }

    public static Optional<RateLimitSnapshot> limit(RepositoryLimits calls, long workspaceId) {
        Long target = WorkReadTarget.connectionId(workspaceId);
        return target == null ? calls.limitOf(workspaceId) : calls.limitOf(workspaceId, target);
    }
}
