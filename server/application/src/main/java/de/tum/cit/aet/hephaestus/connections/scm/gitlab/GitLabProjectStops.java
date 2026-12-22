package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The projects that a workspace stopped on its active GitLab connection. The connection keeps them, so a stop outlives
 * the project's monitor and its mirror.
 *
 * <p>Each change waits for the row of the connection and holds it until the caller's transaction ends.
 */
@NamedInterface(name = "api", propagate = false)
@SourceControlContract
public interface GitLabProjectStops {
    /** Empty when the workspace has no active GitLab connection. */
    Optional<StoppedProjects> find(long workspaceId);

    /**
     * Stops the project under a new receipt, which replaces an earlier one. Without a receipt the project stays stopped,
     * and no kept work of it can be removed.
     *
     * @return {@code false} when the workspace has no active GitLab connection
     */
    boolean stop(long workspaceId, long nativeId, @Nullable UUID receipt);

    /**
     * Ends the stop and its receipt.
     *
     * @return {@code false} when the workspace has no active GitLab connection
     */
    boolean include(long workspaceId, long nativeId);

    /** The connection that keeps the stops, as it is now, and its GitLab server. */
    @NamedInterface(name = "api", propagate = false)
    record StoppedProjects(ConnectionGrant grant, String serverUrl, List<Stop> stops) {
        public StoppedProjects {
            stops = List.copyOf(stops);
        }

        public long connectionId() {
            return grant.connectionId();
        }

        public boolean excludes(long nativeId) {
            return stops.stream().anyMatch(stop -> stop.nativeId() == nativeId);
        }

        /** The receipt that a removal of the project's kept work must name. */
        public Optional<UUID> receipt(long nativeId) {
            return stops.stream()
                    .filter(stop -> stop.nativeId() == nativeId)
                    .findFirst()
                    .map(Stop::receipt);
        }
    }

    @NamedInterface(name = "api", propagate = false)
    record Stop(long nativeId, @Nullable UUID receipt) {}
}
