package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmReadTarget;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GitLabSelectedMembershipProjection.Outcome;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberConnections;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLookup;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceProviderAccounts;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Reads what the members of a workspace that follows only its selected GitLab projects depend on, before GitLab is
 * asked: the workspace's selection, its active GitLab connection and its monitors ({@link #capture}). It checks later,
 * inside the transaction that changes members, that none of it changed while GitLab was read ({@link #unchanged}).
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
class GitLabSelectionSnapshots {

    private static final Logger log = LoggerFactory.getLogger(GitLabSelectionSnapshots.class);

    record Monitored(long nativeId, String path) {}

    record Snapshot(
            long workspaceId,
            ConnectionFencingToken grant,
            long connectionVersion,
            String serverUrl,
            long serverId,
            String group,
            @Nullable Long groupId,
            Map<Long, Monitored> monitors) {}

    /** The snapshot GitLab is read for, or, without one, the outcome that asks GitLab nothing. */
    record Capture(Outcome outcome, @Nullable Snapshot snapshot) {
        static Capture skip(Outcome outcome) {
            return new Capture(outcome, null);
        }

        static Capture of(Snapshot snapshot) {
            return new Capture(Outcome.APPLIED, snapshot);
        }
    }

    private final WorkspaceLookup workspaceLookup;
    private final WorkspaceProviderAccounts providerAccounts;
    private final WorkspaceSyncStates states;
    private final ConnectedProjectRepository connected;
    private final ConnectionLocks locks;
    private final SyncRunFence fence;
    private final ActiveConnections sources;
    private final RepositorySources repositorySources;
    private final MemberConnections memberConnections;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    GitLabSelectionSnapshots(
            WorkspaceLookup workspaceLookup,
            WorkspaceProviderAccounts providerAccounts,
            WorkspaceSyncStates states,
            ConnectedProjectRepository connected,
            ConnectionLocks locks,
            SyncRunFence fence,
            ActiveConnections sources,
            RepositorySources repositorySources,
            MemberConnections memberConnections) {
        this.workspaceLookup = workspaceLookup;
        this.providerAccounts = providerAccounts;
        this.states = states;
        this.connected = connected;
        this.locks = locks;
        this.fence = fence;
        this.sources = sources;
        this.repositorySources = repositorySources;
        this.memberConnections = memberConnections;
    }

    /**
     * The workspace's selection, connection and monitors, read in the caller's transaction, or the outcome that asks
     * GitLab nothing.
     *
     * @param onlyIfPeopleJoin whether to ask GitLab nothing for a connection whose people cannot join
     */
    Capture capture(long workspaceId, boolean onlyIfPeopleJoin) {
        ActiveConnection source = ScmReadTarget.active(sources, workspaceId, IntegrationKind.GITLAB)
                .orElse(null);
        var workspace = workspaceLookup.refreshTeam(workspaceId).orElse(null);
        if (source == null
                || workspace == null
                || (onlyIfPeopleJoin && !memberConnections.of(workspaceId).contains(source.connectionId()))
                || source.accountPath() == null
                || !states.followsSelectedOnly(workspaceId, source.connectionId())) {
            return Capture.skip(Outcome.NOT_SELECTED);
        }
        Optional<Long> serverId = ScmReadTarget.serverId(repositorySources, workspaceId, IntegrationKind.GITLAB);
        Optional<Map<Long, Monitored>> monitored = monitored(workspaceId, source.connectionId(), source.accountPath());
        if (serverId.isEmpty() || monitored.isEmpty()) {
            log.warn("Skipped selected membership changes: reason=unresolvedMonitor, workspaceId={}", workspaceId);
            return Capture.skip(Outcome.UNKNOWN);
        }
        return Capture.of(new Snapshot(
                workspaceId,
                source.fencingToken(),
                source.version(),
                source.serverUrl(),
                serverId.get(),
                source.accountPath(),
                providerAccounts
                        .organizationId(workspaceId, source.connectionId())
                        .orElse(null),
                monitored.get()));
    }

    /**
     * The workspace's monitors by id, each with the project id it names and its path; empty when a monitor names no
     * project id or a path outside the connected group, so it cannot say which project it selected.
     */
    private Optional<Map<Long, Monitored>> monitored(long workspaceId, long connectionId, String group) {
        EntityManager em = Objects.requireNonNull(entityManager);
        String root = group.toLowerCase(Locale.ROOT) + "/";
        Map<Long, Monitored> monitored = new HashMap<>();
        for (ConnectedProject monitor : connected.findAllByWorkspaceIdAndConnectionId(workspaceId, connectionId)) {
            em.refresh(monitor);
            Long nativeId = monitor.getNativeId();
            String path = monitor.getPathWithNamespace();
            if (nativeId == null || !path.toLowerCase(Locale.ROOT).startsWith(root)) {
                return Optional.empty();
            }
            monitored.put(monitor.getId(), new Monitored(nativeId, path));
        }
        return Optional.of(Map.copyOf(monitored));
    }

    /**
     * Whether the connection, the selection, the group link and every monitor are still as the snapshot read them. The
     * connection stays so until the caller's transaction ends. The caller holds the workspace row first.
     */
    boolean unchanged(Snapshot snapshot) {
        long workspaceId = snapshot.workspaceId();
        if (locks.hold(workspaceId, snapshot.grant())
                .filter(held ->
                        held.fencingToken().equals(snapshot.grant()) && held.version() == snapshot.connectionVersion())
                .isEmpty()) {
            return false;
        }
        var workspace = workspaceLookup.refreshTeam(workspaceId).orElse(null);
        if (workspace == null) return false;
        fence.check();
        return sources.findActive(workspaceId, snapshot.grant().connectionId())
                        .filter(source -> snapshot.group().equals(source.accountPath()))
                        .filter(source -> source.serverUrl().equals(snapshot.serverUrl()))
                        .isPresent()
                && states.followsSelectedOnly(workspaceId, snapshot.grant().connectionId())
                && memberConnections.of(workspaceId).contains(snapshot.grant().connectionId())
                && ScmReadTarget.serverId(repositorySources, workspaceId, IntegrationKind.GITLAB)
                        .filter(serverId -> serverId == snapshot.serverId())
                        .isPresent()
                && Objects.equals(
                        providerAccounts
                                .organizationId(workspaceId, snapshot.grant().connectionId())
                                .orElse(null),
                        snapshot.groupId())
                && monitored(workspaceId, snapshot.grant().connectionId(), snapshot.group())
                        .filter(snapshot.monitors()::equals)
                        .isPresent();
    }
}
