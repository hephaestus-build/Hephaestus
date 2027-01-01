package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmReadTarget;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.ProjectStops;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The projects that a workspace stopped on the server of its active GitLab connection.
 *
 * <p>Each change waits for the row of the connection and holds it alone until the caller's transaction ends. A
 * transaction that already shares that row must not call {@link #stop} or {@link #include}: two of them would deadlock.
 */
@Component
@RequiredArgsConstructor
public class ActiveGitLabStops implements ProjectStops {
    private final ConnectionLocks locks;
    private final ActiveConnections sources;
    private final RecordedConnections recorded;
    private final StoppedProjectStore stops;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public ItemKind projectKind() {
        return new ItemKind(ItemKind.GITLAB_PROJECT);
    }

    /** Empty when the workspace has no active GitLab connection. */
    @Transactional(readOnly = true)
    public Optional<StoppedProjects> find(long workspaceId) {
        return ScmReadTarget.active(sources, workspaceId, IntegrationKind.GITLAB)
                .map(source -> projects(workspaceId, source));
    }

    @Transactional(readOnly = true)
    public Optional<StoppedProjects> find(long workspaceId, long connectionId) {
        return sources.findActive(workspaceId, connectionId)
                .filter(source -> IntegrationKind.GITLAB.equals(source.kind()))
                .map(source -> projects(workspaceId, source));
    }

    @Transactional(readOnly = true)
    public Optional<StoppedProjects> findForServer(long workspaceId, String serverUrl) {
        var origin = ScmOrigin.of(serverUrl);
        var matches = sources.activeSources(workspaceId).stream()
                .filter(source -> IntegrationKind.GITLAB.equals(source.kind()))
                .filter(source -> origin.equals(ScmOrigin.of(source.serverUrl())))
                .limit(2)
                .toList();
        return matches.size() == 1 ? Optional.of(projects(workspaceId, matches.getFirst())) : Optional.empty();
    }

    private StoppedProjects projects(long workspaceId, ActiveConnection source) {
        return new StoppedProjects(
                source.fencingToken(),
                source.serverUrl(),
                source.accountPath(),
                stops.stopped(workspaceId, source.connectionId(), source.serverUrl()));
    }

    /**
     * Stops the project under a new receipt, which replaces an earlier one. Without a receipt the project stays stopped,
     * and no kept work of it can be removed.
     *
     * @return {@code false} when the workspace has no active GitLab connection
     */
    @Override
    @Transactional
    public boolean stop(long workspaceId, long connectionId, long nativeId, @Nullable UUID receipt) {
        var source = held(workspaceId, connectionId);
        source.ifPresent(
                active -> stops.stop(workspaceId, active.connectionId(), active.serverUrl(), nativeId, receipt));
        return source.isPresent();
    }

    /**
     * As {@link #stop} without a receipt, on the server of the named connection, for the recovery after a restore. The
     * recovery replays a disconnect first, and a project that was stopped before it stays stopped on that server. No
     * other server runs meanwhile, so nothing holds the connection.
     *
     * @return {@code false} when the workspace has no such GitLab connection
     */
    @Override
    @Transactional
    public boolean stopAgain(long workspaceId, long connectionId, long nativeId) {
        var source =
                recorded.find(workspaceId, connectionId).filter(named -> IntegrationKind.GITLAB.equals(named.kind()));
        source.ifPresent(named -> stops.stop(workspaceId, named.connectionId(), named.serverUrl(), nativeId, null));
        return source.isPresent();
    }

    /**
     * Ends the stop and its receipt.
     *
     * @return {@code false} when the workspace has no active GitLab connection
     */
    @Transactional
    public boolean include(long workspaceId, long connectionId, long nativeId) {
        var source = held(workspaceId, connectionId);
        source.ifPresent(active -> stops.include(workspaceId, active.connectionId(), active.serverUrl(), nativeId));
        return source.isPresent();
    }

    private Optional<ActiveConnection> held(long workspaceId, long connectionId) {
        return sources.findActive(workspaceId, connectionId)
                .filter(source -> IntegrationKind.GITLAB.equals(source.kind()))
                .filter(source -> locks.hold(workspaceId, source.fencingToken()).isPresent());
    }

    /** The receipt is what a removal of the project's kept work must name. */
    public record Stop(long nativeId, @Nullable UUID receipt) {}

    /** The active connection as it is now, its server, and the projects that are stopped there. */
    public record StoppedProjects(
            ConnectionFencingToken fencingToken,
            String serverUrl,
            @Nullable String accountPath,
            List<Stop> stops) {
        public StoppedProjects {
            stops = List.copyOf(stops);
        }

        public long connectionId() {
            return fencingToken.connectionId();
        }

        public Optional<Stop> stop(long nativeId) {
            return stops.stream().filter(stop -> stop.nativeId() == nativeId).findFirst();
        }

        public boolean excludes(long nativeId) {
            return stop(nativeId).isPresent();
        }

        /** The receipt that a removal of the project's kept work must name. */
        public Optional<UUID> receipt(long nativeId) {
            return stop(nativeId).map(Stop::receipt);
        }
    }
}
