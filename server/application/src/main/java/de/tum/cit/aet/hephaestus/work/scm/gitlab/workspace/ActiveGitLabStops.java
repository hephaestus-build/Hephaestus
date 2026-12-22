package de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrants;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnections;
import de.tum.cit.aet.hephaestus.workspaces.spi.StoppedRepositories;
import de.tum.cit.aet.hephaestus.workspaces.spi.StoppedRepositories.Stop;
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
public class ActiveGitLabStops {
    private final ConnectionGrants grants;
    private final SourceConnections sources;
    private final StoppedRepositories stops;

    /** Empty when the workspace has no active GitLab connection. */
    @Transactional(readOnly = true)
    public Optional<StoppedProjects> find(long workspaceId) {
        return sources.findActive(workspaceId, IntegrationKind.GITLAB)
                .map(source -> new StoppedProjects(
                        source.grant(),
                        source.serverUrl(),
                        stops.stopped(workspaceId, IdentityProviderType.GITLAB, source.serverUrl())));
    }

    /**
     * Stops the project under a new receipt, which replaces an earlier one. Without a receipt the project stays stopped,
     * and no kept work of it can be removed.
     *
     * @return {@code false} when the workspace has no active GitLab connection
     */
    @Transactional
    public boolean stop(long workspaceId, long nativeId, @Nullable UUID receipt) {
        var source = held(workspaceId);
        source.ifPresent(
                active -> stops.stop(workspaceId, IdentityProviderType.GITLAB, active.serverUrl(), nativeId, receipt));
        return source.isPresent();
    }

    /**
     * Ends the stop and its receipt.
     *
     * @return {@code false} when the workspace has no active GitLab connection
     */
    @Transactional
    public boolean include(long workspaceId, long nativeId) {
        var source = held(workspaceId);
        source.ifPresent(
                active -> stops.include(workspaceId, IdentityProviderType.GITLAB, active.serverUrl(), nativeId));
        return source.isPresent();
    }

    private Optional<SourceConnection> held(long workspaceId) {
        return grants.holdActive(workspaceId, IntegrationKind.GITLAB)
                .flatMap(held -> sources.findActive(workspaceId, IntegrationKind.GITLAB));
    }

    /** The active connection as it is now, its server, and the projects that are stopped there. */
    public record StoppedProjects(ConnectionGrant grant, String serverUrl, List<Stop> stops) {
        public StoppedProjects {
            stops = List.copyOf(stops);
        }

        public long connectionId() {
            return grant.connectionId();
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
