package de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCommands;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorSources;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryReadersProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryReadersProvider.RepositoryReads;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRepositoryMonitors;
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
            long connectionId,
            long workspaceId,
            long providerId,
            String serverUrl,
            String groupPath,
            Map<String, Set<Long>> originalMonitors) {}

    public record ProjectRead(ConnectionRead connection, long repositoryId, long nativeId, long monitorId) {}

    private final ConnectionCommands connections;
    private final ConnectionQueries connectionQueries;
    private final RepositoryRepository repositories;
    private final WorkspaceRepositoryMonitors monitors;
    private final RepositoryMonitorSources monitorSources;
    private final WorkspaceProviderAccounts providerAccounts;
    private final TransactionTemplate transactions;
    private final RepositoryReadersProvider repositoryReaders;
    private final IdentityProviderLookup providers;

    public RepositoryReads beginRepositoryReads(ConnectionRead connection) {
        return repositoryReaders.beginRepositoryReads(connection.workspaceId(), connection.providerId());
    }

    @Transactional(readOnly = true)
    public Optional<ConnectionRead> captureConnection(long workspaceId, long providerId) {
        return captureConnection(workspaceId, providers.findById(providerId).orElseThrow(), true);
    }

    public Map<Long, IdentityProviderLookup.Provider> providersFor(Set<Long> ids) {
        return providers.requireByIds(ids);
    }

    private Optional<ConnectionRead> captureConnection(
            long workspaceId, IdentityProviderLookup.Provider provider, boolean discovery) {
        if (provider.type() != IdentityProviderType.GITLAB) return Optional.empty();
        Map<String, Set<Long>> original = new HashMap<>();
        if (discovery) {
            for (RepositoryToMonitor monitor : monitors.monitors(workspaceId)) {
                String key = "id:" + monitor.getNativeId();
                original.computeIfAbsent(key, ignored -> new HashSet<>()).add(monitor.getId());
            }
        }
        return connectionQueries
                .findActive(workspaceId, IntegrationKind.GITLAB)
                .filter(connection -> connection.config() instanceof GitLabConfig)
                .flatMap(connection -> providerAccounts
                        .providerAccount(workspaceId)
                        .map(policy -> new ConnectionRead(
                                connection.id(),
                                workspaceId,
                                provider.id(),
                                provider.serverUrl(),
                                policy.accountLogin(),
                                original.entrySet().stream()
                                        .collect(Collectors.toUnmodifiableMap(
                                                Map.Entry::getKey, entry -> Set.copyOf(entry.getValue()))))));
    }

    @Transactional(readOnly = true)
    public Optional<ProjectRead> capture(long workspaceId, Repository supplied) {
        return captureProject(workspaceId, supplied);
    }

    private Optional<ProjectRead> captureProject(long workspaceId, Repository supplied) {
        return repositories.findById(supplied.getId()).flatMap(repository -> {
            var provider = providers.findById(repository.getProviderId()).orElseThrow();
            return captureConnection(workspaceId, provider, false)
                    .flatMap(connection -> captureProject(connection, repository));
        });
    }

    @Transactional(readOnly = true)
    public Optional<ProjectRead> capture(
            long workspaceId, Repository supplied, Map<Long, IdentityProviderLookup.Provider> instances) {
        var provider = Objects.requireNonNull(instances.get(supplied.getProviderId()));
        return repositories
                .findById(supplied.getId())
                .flatMap(repository -> captureConnection(workspaceId, provider, false)
                        .flatMap(connection -> captureProject(connection, repository)));
    }

    private Optional<ProjectRead> captureProject(ConnectionRead connection, Repository repository) {
        if (repository.getNativeId() == null
                || !Objects.equals(repository.getProviderId(), connection.providerId())
                || !allowed(
                        connection,
                        repository.getNativeId(),
                        repository.getNameWithOwner(),
                        connection.serverUrl(),
                        false)) return Optional.empty();
        return monitors.monitorsOfRepository(connection.workspaceId(), repository.getId()).stream()
                .min(Comparator.comparing(RepositoryToMonitor::getId))
                .map(monitor ->
                        new ProjectRead(connection, repository.getId(), repository.getNativeId(), monitor.getId()));
    }

    @Transactional(readOnly = true)
    public Optional<ProjectRead> capture(ConnectionRead discovery, Repository repository) {
        Set<Long> expected = originalMonitors(discovery, repository.getNativeId());
        return captureProject(discovery.workspaceId(), repository)
                .filter(read -> read.connection().connectionId() == discovery.connectionId())
                .filter(read -> expected.isEmpty() || expected.contains(read.monitorId()));
    }

    /** Called inside the transaction which will perform the first project/user/work write. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(ProjectRead read) {
        return holdCurrent(read);
    }

    private boolean holdCurrent(ProjectRead read) {
        ConnectionRead connection = read.connection();
        connections.holdLifecycleLock(connection.workspaceId(), connection.connectionId());
        return repositories
                .findById(read.repositoryId())
                .filter(repository -> Objects.equals(repository.getNativeId(), read.nativeId())
                        && Objects.equals(repository.getProviderId(), connection.providerId())
                        && allowed(
                                connection,
                                repository.getNativeId(),
                                repository.getNameWithOwner(),
                                connection.serverUrl(),
                                true)
                        && monitorSources.sourceRepositoryIds(read.monitorId()).contains(read.repositoryId()))
                .isPresent();
    }

    public <T> Optional<T> write(ProjectRead read, Supplier<@Nullable T> write) {
        return Optional.ofNullable(transactions.execute(status -> holdCurrent(read) ? write.get() : null));
    }

    public boolean current(ProjectRead read) {
        return write(read, () -> true).orElse(false);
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
            connections.holdLifecycleLock(read.workspaceId(), read.connectionId());
            Set<Long> original = originalMonitors(read, nativeId);
            if (!original.isEmpty() && original.stream().noneMatch(monitorSources::exists)) return null;
            if (selected(read.workspaceId())
                    && original.stream()
                            .map(monitorSources::find)
                            .flatMap(Optional::stream)
                            .noneMatch(monitor -> Objects.equals(monitor.getNativeId(), nativeId))) return null;
            return allowed(read, nativeId, path, serverUrl, true) ? write.get() : null;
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
                && (!selected(workspaceId)
                        || !monitors.monitorsOfRepository(workspaceId, repository.getId())
                                .isEmpty())
                && connections
                        .configurationInState(
                                read.connection().workspaceId(),
                                read.connection().connectionId(),
                                IntegrationState.ACTIVE)
                        .filter(GitLabConfig.class::isInstance)
                        .map(GitLabConfig.class::cast)
                        .filter(config -> !config.projectExclusions().excludes(repository.getNativeId()))
                        .isPresent();
    }

    private boolean allowed(ConnectionRead read, long nativeId, String path, String serverUrl, boolean locked) {
        Optional<GitLabConfig> config = locked
                ? connections
                        .configurationInState(read.workspaceId(), read.connectionId(), IntegrationState.ACTIVE)
                        .filter(GitLabConfig.class::isInstance)
                        .map(GitLabConfig.class::cast)
                : connectionQueries
                        .findReferenced(new IntegrationRef(
                                IntegrationKind.GITLAB, read.workspaceId(), null, read.connectionId()))
                        .filter(connection -> connection.state() == IntegrationState.ACTIVE)
                        .map(ConnectionQueries.ConnectionView::config)
                        .filter(GitLabConfig.class::isInstance)
                        .map(GitLabConfig.class::cast);
        GitLabConfig current = config.orElse(null);
        if (current == null
                || !ScmOrigin.of(current.serverUrl()).equals(ScmOrigin.of(serverUrl))
                || providerAccounts
                        .providerAccount(read.workspaceId())
                        .filter(policy -> policy.accountLogin().equals(read.groupPath()))
                        .filter(policy -> contains(policy.accountLogin(), path))
                        .isEmpty()) return false;
        return !current.projectExclusions().excludes(nativeId);
    }

    /** Whether the workspace monitors only the projects it selected, as stored now. */
    private boolean selected(long workspaceId) {
        return providerAccounts
                .providerAccount(workspaceId)
                .filter(policy -> policy.repositorySelection() == RepositorySelection.SELECTED)
                .isPresent();
    }

    private static Set<Long> originalMonitors(ConnectionRead read, long nativeId) {
        return read.originalMonitors().getOrDefault("id:" + nativeId, Set.of());
    }

    private static boolean contains(String group, String path) {
        String root = group.toLowerCase(Locale.ROOT);
        String candidate = path.toLowerCase(Locale.ROOT);
        return candidate.startsWith(root + "/");
    }
}
