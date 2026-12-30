package de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorSources;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.RepositoryReads;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.work.sync.WorkReadTarget;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import java.util.Comparator;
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
    private final RepositoryRepository repositories;
    private final WorkspaceRepositoryMonitors monitors;
    private final RepositoryMonitorSources monitorSources;
    private final WorkspaceSyncStates states;
    private final TransactionTemplate transactions;
    private final RepositoryReadersProvider repositoryReaders;
    private final IdentityProviderLookup providers;

    public RepositoryReads beginRepositoryReads(ConnectionRead connection) {
        return repositoryReaders.beginRepositoryReads(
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
            for (RepositoryToMonitor monitor : monitors.monitors(workspaceId)) {
                if (monitor.getConnectionId() != stopped.get().connectionId()) continue;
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
    public Optional<ProjectRead> capture(long workspaceId, Repository supplied) {
        return captureProject(workspaceId, supplied, null);
    }

    private Optional<ProjectRead> captureProject(long workspaceId, Repository supplied, @Nullable Long connectionId) {
        return repositories.findById(supplied.getId()).flatMap(repository -> {
            var provider = providers.findById(repository.getProviderId()).orElseThrow();
            return captureConnection(workspaceId, provider, false, connectionId)
                    .flatMap(connection -> captureProject(connection, repository));
        });
    }

    @Transactional(readOnly = true)
    public Optional<ProjectRead> capture(
            long workspaceId, Repository supplied, Map<Long, IdentityProviderLookup.Provider> instances) {
        var provider = Objects.requireNonNull(instances.get(supplied.getProviderId()));
        return repositories
                .findById(supplied.getId())
                .flatMap(repository -> captureConnection(workspaceId, provider, false, null)
                        .flatMap(connection -> captureProject(connection, repository)));
    }

    private Optional<ProjectRead> captureProject(ConnectionRead connection, Repository repository) {
        if (repository.getNativeId() == null
                || !Objects.equals(repository.getProviderId(), connection.providerId())
                || !allowed(
                        connection, repository.getNativeId(), repository.getNameWithOwner(), connection.serverUrl()))
            return Optional.empty();
        return monitors.monitorsOfRepository(connection.workspaceId(), repository.getId()).stream()
                .filter(monitor -> monitor.getConnectionId() == connection.connectionId())
                .min(Comparator.comparing(RepositoryToMonitor::getId))
                .map(monitor ->
                        new ProjectRead(connection, repository.getId(), repository.getNativeId(), monitor.getId()));
    }

    @Transactional(readOnly = true)
    public Optional<ProjectRead> capture(ConnectionRead discovery, Repository repository) {
        Set<Long> expected = discovery.originalMonitorsOf(repository.getNativeId());
        return captureProject(discovery.workspaceId(), repository, discovery.connectionId())
                .filter(read -> read.connection().fencingToken().equals(discovery.fencingToken()))
                .filter(read -> expected.isEmpty() || expected.contains(read.monitorId()));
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
        return repositories
                .findById(read.repositoryId())
                .filter(repository -> Objects.equals(repository.getNativeId(), read.nativeId())
                        && Objects.equals(repository.getProviderId(), connection.providerId())
                        && allowed(
                                connection,
                                repository.getNativeId(),
                                repository.getNameWithOwner(),
                                connection.serverUrl())
                        && monitorSources.sourceRepositoryIds(read.monitorId()).contains(read.repositoryId()))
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
            if (!original.isEmpty() && original.stream().noneMatch(monitorSources::exists)) return null;
            if (states.followsSelectedOnly(read.workspaceId(), read.connectionId())
                    && original.stream()
                            .map(monitorSources::find)
                            .flatMap(Optional::stream)
                            .noneMatch(monitor -> Objects.equals(monitor.getNativeId(), nativeId))) return null;
            return allowed(read, nativeId, path, serverUrl) ? write.get() : null;
        }));
    }

    /**
     * Whether held work may relate to, and so change or show, {@code repository}. A workspace that selected its
     * projects relates only to a repository it monitors now.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean allowsReference(ProjectRead read, Repository repository) {
        long workspaceId = read.connection().workspaceId();
        return Objects.equals(repository.getProviderId(), read.connection().providerId())
                && (!states.followsSelectedOnly(workspaceId, read.connection().connectionId())
                        || monitors.monitorsOfRepository(workspaceId, repository.getId()).stream()
                                .anyMatch(monitor -> monitor.getConnectionId()
                                        == read.connection().connectionId()))
                && followed(workspaceId, read.connection().connectionId(), repository.getNativeId());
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
