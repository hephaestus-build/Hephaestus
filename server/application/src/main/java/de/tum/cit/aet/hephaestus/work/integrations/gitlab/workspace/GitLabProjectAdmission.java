package de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReaders.RepositoryReads;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.work.sync.WorkReadTarget;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** GitLab reads retain their connection and monitor lifetime until their short persistence transaction. */
@Component
@RequiredArgsConstructor
public class GitLabProjectAdmission {
    public record ConnectionRead(
            ConnectionFencingToken fencingToken,
            long workspaceId,
            long providerId,
            String serverUrl,
            String groupPath,
            Map<String, Set<Long>> originalMonitors) {
        public long connectionId() {
            return fencingToken.connectionId();
        }

        Set<Long> originalMonitorsOf(long nativeId) {
            return originalMonitors.getOrDefault("id:" + nativeId, Set.of());
        }
    }

    public record ProjectRead(ConnectionRead connection, long repositoryId, long nativeId, long monitorId) {}

    private final ConnectionLocks locks;
    private final SyncRunFence fence;
    private final ActiveGitLabStops stops;
    private final ProjectRepository projects;
    private final ConnectedProjectRepository connected;
    private final WorkspaceSyncStates states;
    private final TransactionTemplate transactions;
    private final SyncTargetProvider syncTargetProvider;
    private final IdentityProviderLookup providers;

    public RepositoryReads beginRepositoryReads(ConnectionRead connection) {
        return syncTargetProvider.beginRepositoryReads(
                connection.workspaceId(), connection.providerId(), connection.connectionId());
    }

    @Transactional(readOnly = true)
    public Optional<ConnectionRead> captureConnection(long workspaceId, long providerId) {
        return captureConnection(workspaceId, providers.findById(providerId).orElseThrow(), true, null);
    }

    @Transactional(readOnly = true)
    public Optional<ConnectionRead> captureConnection(long workspaceId, long providerId, long connectionId) {
        return captureConnection(workspaceId, providers.findById(providerId).orElseThrow(), true, connectionId);
    }

    public Map<Long, IdentityProviderLookup.Provider> providersFor(Set<Long> ids) {
        return providers.requireByIds(ids);
    }

    private Optional<ConnectionRead> captureConnection(
            long workspaceId,
            IdentityProviderLookup.Provider provider,
            boolean discovery,
            @Nullable Long connectionId) {
        if (provider.type() != IdentityProviderType.GITLAB) return Optional.empty();
        var target = connectionId != null ? connectionId : WorkReadTarget.connectionId(workspaceId);
        if (target != null) WorkReadTarget.requireTarget(workspaceId, target);
        var stopped = (target == null
                        ? stops.findForServer(workspaceId, provider.serverUrl())
                        : stops.find(workspaceId, target))
                .filter(current -> ScmOrigin.of(current.serverUrl()).equals(ScmOrigin.of(provider.serverUrl())));
        if (stopped.isEmpty()) return Optional.empty();
        SyncRunFence.requireSource(workspaceId, stopped.get().fencingToken());
        Map<String, Set<Long>> original = new HashMap<>();
        if (discovery) {
            for (var monitor : connected.findAllByWorkspaceIdAndConnectionId(
                    workspaceId, stopped.get().connectionId())) {
                String key = "id:" + monitor.getNativeId();
                original.computeIfAbsent(key, ignored -> new HashSet<>()).add(monitor.getId());
            }
        }
        return stopped.flatMap(connection -> Optional.ofNullable(connection.accountPath())
                .map(group -> new ConnectionRead(
                        connection.fencingToken(),
                        workspaceId,
                        provider.id(),
                        provider.serverUrl(),
                        group,
                        original.entrySet().stream()
                                .collect(Collectors.toUnmodifiableMap(
                                        Map.Entry::getKey, entry -> Set.copyOf(entry.getValue()))))));
    }

    @Transactional(readOnly = true)
    public Optional<ProjectRead> capture(long workspaceId, Project supplied) {
        return captureProject(workspaceId, supplied.getId(), null);
    }

    /** For callers that still read the shared repositories: a project has the id of its repository. */
    @Transactional(readOnly = true)
    public Optional<ProjectRead> capture(long workspaceId, Repository supplied) {
        return captureProject(workspaceId, supplied.getId(), null);
    }

    private Optional<ProjectRead> captureProject(long workspaceId, long projectId, @Nullable Long connectionId) {
        return projects.findById(projectId).flatMap(project -> {
            var provider = providers.findById(project.getProviderId()).orElseThrow();
            return captureConnection(workspaceId, provider, false, connectionId)
                    .flatMap(connection -> captureProject(connection, project));
        });
    }

    @Transactional(readOnly = true)
    public Optional<ProjectRead> capture(
            long workspaceId, Repository supplied, Map<Long, IdentityProviderLookup.Provider> instances) {
        return capture(workspaceId, supplied.getId(), instances);
    }

    @Transactional(readOnly = true)
    public Optional<ProjectRead> capture(
            long workspaceId, long projectId, Map<Long, IdentityProviderLookup.Provider> instances) {
        return projects.findById(projectId)
                .flatMap(project -> captureConnection(
                                workspaceId,
                                Objects.requireNonNull(instances.get(project.getProviderId())),
                                false,
                                null)
                        .flatMap(connection -> captureProject(connection, project)));
    }

    private Optional<ProjectRead> captureProject(ConnectionRead connection, Project project) {
        if (!Objects.equals(project.getProviderId(), connection.providerId())
                || !allowed(connection, project.getNativeId(), project.getPathWithNamespace(), connection.serverUrl()))
            return Optional.empty();
        return connected
                .findIdCovering(connection.workspaceId(), connection.connectionId(), project.getId())
                .map(id -> new ProjectRead(connection, project.getId(), project.getNativeId(), id));
    }

    @Transactional(readOnly = true)
    public Optional<ProjectRead> capture(ConnectionRead discovery, Project project) {
        Set<Long> expected = discovery.originalMonitorsOf(project.getNativeId());
        return captureProject(discovery.workspaceId(), project.getId(), discovery.connectionId())
                .filter(read -> read.connection().fencingToken().equals(discovery.fencingToken()))
                .filter(read -> expected.isEmpty() || expected.contains(read.monitorId()));
    }

    /** As {@link #capture(long, Repository)}. */
    @Transactional(readOnly = true)
    public Optional<ProjectRead> capture(ConnectionRead discovery, Repository repository) {
        return projects.findById(repository.getId()).flatMap(project -> capture(discovery, project));
    }

    /**
     * Called inside the transaction which will perform the first project/user/work write. A disconnect, a new token, Stop
     * and Add wait for that transaction; other writes of the connection do not. A transaction that also takes the
     * connection alone, as {@link GitLabRouteWrites#holdActive} does, must do that first.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(ProjectRead read) {
        return holdCurrent(read);
    }

    private boolean holdCurrent(ProjectRead read) {
        ConnectionRead connection = read.connection();
        if (!held(connection)) return false;
        return projects.findById(read.repositoryId())
                .filter(project -> Objects.equals(project.getNativeId(), read.nativeId())
                        && Objects.equals(project.getProviderId(), connection.providerId())
                        && allowed(
                                connection,
                                project.getNativeId(),
                                project.getPathWithNamespace(),
                                connection.serverUrl()))
                .flatMap(project ->
                        connected.findIdCovering(connection.workspaceId(), connection.connectionId(), project.getId()))
                .filter(id -> id == read.monitorId())
                .isPresent();
    }

    /**
     * The read for one page of a listing. Take it before the page is asked for, and write the page with it: a token that
     * was renewed since {@code start} then authorizes both. What the whole listing proves, such as a deletion or how far
     * the sync came, is written with {@code start}. So a listing during which the token was renewed proves nothing, and
     * the next run repeats it.
     *
     * @throws ConnectionEndedException after a disconnect or a reconnect
     */
    public ProjectRead renewed(ProjectRead start) {
        return new ProjectRead(renewed(start.connection()), start.repositoryId(), start.nativeId(), start.monitorId());
    }

    /** As {@link #renewed(ProjectRead)}, for a listing of the group. */
    public ConnectionRead renewed(ConnectionRead start) {
        return now(start).orElseThrow(() -> new ConnectionEndedException(start.workspaceId()));
    }

    /** {@code start} with the token of now. Empty after a disconnect or a reconnect. */
    private Optional<ConnectionRead> now(ConnectionRead start) {
        var began = start.fencingToken();
        return stops.find(start.workspaceId(), start.connectionId())
                .map(ActiveGitLabStops.StoppedProjects::fencingToken)
                .filter(token -> token.connectionId() == began.connectionId()
                        && token.lifecycleGeneration() == began.lifecycleGeneration())
                .map(token -> new ConnectionRead(
                        token,
                        start.workspaceId(),
                        start.providerId(),
                        start.serverUrl(),
                        start.groupPath(),
                        start.originalMonitors()));
    }

    public <T> Optional<T> write(ProjectRead read, Supplier<@Nullable T> write) {
        var connection = read.connection();
        return WorkReadTarget.withConnection(
                connection.workspaceId(),
                connection.connectionId(),
                () -> Optional.ofNullable(transactions.execute(status -> holdCurrent(read) ? write.get() : null)));
    }

    /** Runs the write of what the group itself says, not of a project in it, while the connection of the read holds. */
    public <T> Optional<T> writeGroup(ConnectionRead read, Supplier<@Nullable T> write) {
        return Optional.ofNullable(transactions.execute(status -> held(read) ? write.get() : null));
    }

    /** Whether a job goes on with the project. It does so with a renewed token. */
    public boolean current(ProjectRead read) {
        return now(read.connection())
                .map(connection -> new ProjectRead(connection, read.repositoryId(), read.nativeId(), read.monitorId()))
                .flatMap(now -> write(now, () -> true))
                .orElse(false);
    }

    public boolean runWrite(ProjectRead read, Runnable write) {
        return write(read, () -> {
                    write.run();
                    return true;
                })
                .orElse(false);
    }

    /**
     * Discovery may create a fresh monitor, but must check its original connection and the current exclusion first. A
     * workspace that selected its projects admits only a project one of its original monitors still names by id, so
     * no project row is written for a project outside the selection, and a later Add lends nothing to this read.
     */
    public <T> Optional<T> discover(
            ConnectionRead read, long nativeId, String path, String serverUrl, Supplier<@Nullable T> write) {
        return Optional.ofNullable(transactions.execute(status -> {
            if (!held(read)) return null;
            Set<Long> original = read.originalMonitorsOf(nativeId);
            boolean stillConnected = connected
                    .findByWorkspaceIdAndConnectionIdAndNativeId(read.workspaceId(), read.connectionId(), nativeId)
                    .filter(project -> original.contains(project.getId()))
                    .isPresent();
            if (!original.isEmpty() && !stillConnected) return null;
            if (states.followsSelectedOnly(read.workspaceId(), read.connectionId()) && !stillConnected) return null;
            return allowed(read, nativeId, path, serverUrl) ? write.get() : null;
        }));
    }

    /**
     * Whether held work may relate to, and so change or show, {@code project}. A workspace that selected its
     * projects relates only to a project it connects now.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean allowsReference(ProjectRead read, Project project) {
        long workspaceId = read.connection().workspaceId();
        long connectionId = read.connection().connectionId();
        return Objects.equals(project.getProviderId(), read.connection().providerId())
                && (!states.followsSelectedOnly(workspaceId, connectionId)
                        || connected
                                .findIdCovering(workspaceId, connectionId, project.getId())
                                .isPresent())
                && followed(workspaceId, connectionId, project.getNativeId());
    }

    /** As {@link #capture(long, Repository)}. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean allowsReference(ProjectRead read, Repository repository) {
        return projects.findById(repository.getId())
                .filter(project -> allowsReference(read, project))
                .isPresent();
    }

    /** Whether the connection is active and the workspace did not stop the project on it. */
    boolean followed(long workspaceId, long connectionId, long nativeId) {
        return stops.find(workspaceId, connectionId)
                .filter(current -> current.connectionId() == connectionId)
                .filter(current -> !current.excludes(nativeId))
                .isPresent();
    }

    /** Holds the connection for the caller's transaction, unless it or the token of the read ended. */
    public boolean held(ConnectionRead read) {
        if (!locks.share(read.workspaceId(), read.fencingToken())) return false;
        fence.check();
        return true;
    }

    private boolean allowed(ConnectionRead read, long nativeId, String path, String serverUrl) {
        return stops.find(read.workspaceId(), read.connectionId())
                        .filter(current -> current.connectionId() == read.connectionId())
                        .filter(current -> ScmOrigin.of(current.serverUrl()).equals(ScmOrigin.of(serverUrl)))
                        .filter(current -> !current.excludes(nativeId))
                        .filter(current -> read.groupPath().equals(current.accountPath()))
                        .isPresent()
                && contains(read.groupPath(), path);
    }

    /** Whether {@code path} lies below {@code group}. GitLab paths compare case-insensitively. */
    static boolean contains(String group, String path) {
        String root = group.toLowerCase(Locale.ROOT);
        String candidate = path.toLowerCase(Locale.ROOT);
        return candidate.startsWith(root + "/");
    }
}
