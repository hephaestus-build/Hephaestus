package de.tum.cit.aet.hephaestus.work.scm.common;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** Nested reads stay on the connection of the capture, delivery or job. */
public final class ScmReadTarget {
    private record Target(long workspaceId, long connectionId) {}

    private static final ScopedValue<Target> BOUND = ScopedValue.newInstance();

    private ScmReadTarget() {}

    public static <T> T withConnection(long workspaceId, long connectionId, Supplier<T> body) {
        requireTarget(workspaceId, connectionId);
        return ScopedValue.where(BOUND, new Target(workspaceId, connectionId)).call(body::get);
    }

    public static @Nullable Long connectionId(long workspaceId) {
        if (BOUND.isBound()) {
            var target = BOUND.get();
            if (target.workspaceId() != workspaceId) throw new ConnectionEndedException(workspaceId);
            return target.connectionId();
        }
        var run = SyncRunFence.current().orElse(null);
        if (run == null) return null;
        if (run.workspaceId() != workspaceId) throw new ConnectionEndedException(workspaceId);
        return run.connectionId();
    }

    public static void requireTarget(long workspaceId, long connectionId) {
        Long target = connectionId(workspaceId);
        if (target != null && target != connectionId) throw new ConnectionEndedException(workspaceId);
    }

    public static Optional<ActiveConnection> active(ActiveConnections sources, long workspaceId, IntegrationKind kind) {
        Long target = connectionId(workspaceId);
        if (target == null) return sources.findActive(workspaceId, kind);
        var source = sources.findActive(workspaceId, target).filter(active -> kind.equals(active.kind()));
        source.ifPresent(active -> SyncRunFence.requireSource(workspaceId, active.fencingToken()));
        return source;
    }

    public static Optional<Long> providerId(RepositorySources sources, long workspaceId, IntegrationKind kind) {
        Long target = connectionId(workspaceId);
        return target == null
                ? sources.providerId(workspaceId, kind)
                : Optional.ofNullable(sources.providerIds(workspaceId).get(target));
    }

    public static GitHubCalls.Access access(GitHubCalls calls, long workspaceId) {
        Long target = connectionId(workspaceId);
        return target == null ? calls.ofWorkspace(workspaceId) : calls.ofWorkspace(workspaceId, target);
    }

    public static GitLabCalls.Access access(GitLabCalls calls, long workspaceId) {
        Long target = connectionId(workspaceId);
        return target == null ? calls.ofWorkspace(workspaceId) : calls.ofWorkspace(workspaceId, target);
    }

    public static Optional<RateLimitSnapshot> limit(GitHubCalls calls, long workspaceId) {
        Long target = connectionId(workspaceId);
        return target == null ? calls.limitOf(workspaceId) : calls.limitOf(workspaceId, target);
    }

    public static Optional<RateLimitSnapshot> limit(GitLabCalls calls, long workspaceId) {
        Long target = connectionId(workspaceId);
        return target == null ? calls.limitOf(workspaceId) : calls.limitOf(workspaceId, target);
    }
}
