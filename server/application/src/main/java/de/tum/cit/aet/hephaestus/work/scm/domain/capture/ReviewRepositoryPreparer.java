package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.cache.SnapshotMemo;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCloneUrl;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.scm.spi.ScmTokenSource;
import de.tum.cit.aet.hephaestus.work.scm.spi.ScmTokenUnavailableException;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Authorizes the exact provider repository before Git credentials cross its boundary. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewRepositoryPreparer {
    private final GitRepositoryManager git;
    private final PullRequestRepository pullRequests;
    private final SourceConnections connections;
    private final List<ScmTokenSource> tokenSources;
    private final RepositoryRepository repositories;
    private final IdentityProviderLookup providers;
    /** One authorization per piece of work and connection in a snapshot read: every source of a capture asks again. */
    private final SnapshotMemo<AccessKey, Access> accesses = new SnapshotMemo<>(Access.class);

    public boolean isEnabled() {
        return git.isEnabled();
    }

    /** The reviewed repository of pinned work, authorized for the workspace: what {@link #fetch} syncs. */
    public record Remote(RepositoryKey key, String cloneUrl, ScmTokenSource source, ScmCapturedWork work) {}

    public record PreparedReview(RepositoryKey key, String head, String target) {}

    @Transactional(readOnly = true)
    public RepositoryKey authorize(ScmCaptureContext capture) {
        return authorized(capture.pinned(), capture.work()).key();
    }

    @Transactional(readOnly = true)
    public Remote remote(ItemSnapshot pinned, ScmCapturedWork work) {
        return authorized(pinned, work);
    }

    public record CheckoutRepository(
            long id, String path, @Nullable String defaultBranch) {}

    /** Only repositories on this source and origin may use its credential. */
    public record PermittedRepositories(
            IntegrationKind kind, String serverUrl, List<CheckoutRepository> repositories) {}

    @Transactional(readOnly = true)
    public Optional<PermittedRepositories> permittedRepositories(long workspaceId) {
        var source = activeTokenSource(workspaceId).orElse(null);
        if (source == null) return Optional.empty();
        var serverUrl = source.serverUrl(workspaceId).orElse(null);
        if (serverUrl == null) return Optional.empty();
        var origin = ScmOrigin.of(serverUrl);
        if (origin.isEmpty()) return Optional.empty();
        var kind = source.kind();
        var monitored = repositories.findMonitoredRepositories(workspaceId);
        var instances = providers.requireByIds(monitored.stream()
                .map(RepositoryRepository.MonitoredRepositoryRow::getProviderId)
                .collect(Collectors.toSet()));
        var permitted = monitored.stream()
                .filter(row -> {
                    var provider = Objects.requireNonNull(instances.get(row.getProviderId()));
                    return provider.kind() == kind
                            && ScmOrigin.of(provider.serverUrl()).equals(origin);
                })
                .map(row -> new CheckoutRepository(row.getId(), row.getNameWithOwner(), row.getDefaultBranch()))
                .toList();
        return Optional.of(new PermittedRepositories(kind, serverUrl, permitted));
    }

    /** The connection can change between listing the repositories and asking for a credential. */
    Optional<ScmTokenSource> currentSource(long workspaceId, PermittedRepositories permitted) {
        return activeTokenSource(workspaceId)
                .filter(source -> source.kind() == permitted.kind())
                .filter(source -> source.serverUrl(workspaceId)
                        .map(permitted.serverUrl()::equals)
                        .orElse(false));
    }

    /** The credential source of the workspace's active SCM connection. */
    private Optional<ScmTokenSource> activeTokenSource(long workspaceId) {
        return connections
                .findActive(workspaceId)
                .flatMap(active -> tokenSources.stream()
                        .filter(candidate -> candidate.kind() == active.kind())
                        .findFirst());
    }

    private Remote authorized(ItemSnapshot pinned, ScmCapturedWork work) {
        var key = new AccessKey(
                pinned.item().workspaceId(),
                scmIntegration(pinned),
                work.sourceId(),
                work.repositoryId(),
                work.repositoryPath());
        var granted = accesses.get(key, () -> access(pinned, work));
        return new Remote(granted.key(), granted.cloneUrl(), granted.source(), work);
    }

    /** Everything {@link #access} reads from its arguments, so two equal keys read the same rows. */
    private record AccessKey(
            long workspaceId,
            WorkspaceConnectionRef integration,
            long sourceId,
            long repositoryId,
            String repositoryPath) {}

    private record Access(RepositoryKey key, String cloneUrl, ScmTokenSource source) {}

    private Access access(ItemSnapshot pinned, ScmCapturedWork work) {
        long workspaceId = pinned.item().workspaceId();
        var repository = pullRequests
                .findReviewRepository(work.sourceId())
                .orElseThrow(() ->
                        new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "Reviewed pull request is unavailable"));
        if (!Objects.equals(repository.id(), work.repositoryId())
                || !work.repositoryPath().equals(repository.path())
                || !repositories.isMonitored(workspaceId, work.repositoryId()))
            throw new ItemCaptureException(
                    ItemCaptureCode.ITEM_NOT_VISIBLE, "Workspace does not monitor the pinned repository");
        var integration = scmIntegration(pinned);
        long connectionId = connections
                .findActive(workspaceId, integration.kind())
                .map(SourceConnection::connectionId)
                .orElseThrow(() ->
                        new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "SCM connection is unavailable"));
        if (integration.workspaceId() != workspaceId || integration.connectionId() != connectionId)
            throw new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "SCM connection changed");
        var source = tokenSources.stream()
                .filter(candidate -> candidate.kind() == integration.kind())
                .findFirst()
                .orElseThrow(() -> new ItemCaptureException(
                        ItemCaptureCode.SOURCE_NOT_READY, "SCM credential source is unavailable"));
        String serverUrl = source.serverUrl(workspaceId)
                .orElseThrow(
                        () -> new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "SCM server is unavailable"));
        var provider = providers
                .findById(Objects.requireNonNull(repository.providerId()))
                .orElseThrow(() -> new ItemCaptureException(
                        ItemCaptureCode.STORED_RECORD_INVALID, "Repository provider is missing"));
        if (provider.kind() != integration.kind()
                || !ScmOrigin.of(serverUrl).equals(ScmOrigin.of(provider.serverUrl())))
            throw new ItemCaptureException(
                    ItemCaptureCode.ITEM_NOT_VISIBLE, "Repository belongs to another provider instance");
        String cloneUrl = GitCloneUrl.of(serverUrl, work.repositoryPath())
                .orElseThrow(() -> new ItemCaptureException(
                        ItemCaptureCode.STORED_RECORD_INVALID,
                        "Repository has an invalid provider path: repositoryId=" + work.repositoryId()));
        return new Access(new RepositoryKey(workspaceId, work.repositoryId()), cloneUrl, source);
    }

    /**
     * Mints the credential and fetches the mirror and, for a head that no branch reaches, the provider's review ref.
     * Neither call has a time bound, so a transaction that waited on them would hold its connection and row locks for as
     * long as the provider takes.
     */
    public void fetch(Remote remote) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A reviewed repository fetches only outside a database transaction");
        var range = range(remote.work());
        var key = remote.key();
        String token;
        try {
            token = remote.source()
                    .accessToken(key.workspaceId(), remote.cloneUrl())
                    .orElseThrow(() -> new ItemCaptureException(
                            ItemCaptureCode.SOURCE_NOT_READY, "SCM credentials are unavailable"));
        } catch (ScmTokenUnavailableException e) {
            throw new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "The SCM gave no access token now", e);
        }
        git.ensureRepository(key, remote.cloneUrl(), token);
        if (!git.commitExists(key, range.head()))
            remote.source()
                    .reviewHeadRef(remote.work().number())
                    .ifPresent(ref -> git.fetchRemoteCommit(key, remote.cloneUrl(), ref, range.head(), token));
    }

    /**
     * The pinned range in the mirror that {@link #fetch} synced; it reads only the database and the mirror. A mirror that
     * is not on this server, as after an eviction, does not hold the range.
     */
    public PreparedReview prepare(ScmCaptureContext capture) {
        var key = authorized(capture.pinned(), capture.work()).key();
        var range = range(capture.work());
        if (!git.isRepositoryCloned(key)
                || !git.commitExists(key, range.head())
                || !git.commitExists(key, range.target()))
            throw new ItemCaptureException(
                    ItemCaptureCode.VERSION_UNAVAILABLE, "Pinned review diff range is unavailable");
        return new PreparedReview(key, range.head(), range.target());
    }

    private record Range(String head, String target) {}

    private static Range range(ScmCapturedWork work) {
        String head = Objects.requireNonNull(work.head(), "Pinned SCM work has no head");
        String base = Objects.requireNonNull(work.base(), "Pinned SCM work has no base");
        if (!head.matches("[0-9a-f]{40}|[0-9a-f]{64}") || !base.matches("[0-9a-f]{40}|[0-9a-f]{64}"))
            throw new ItemCaptureException(
                    ItemCaptureCode.VERSION_UNAVAILABLE, "Pinned SCM version has invalid Git object ids");
        return new Range(head, base);
    }

    /** SCM work always arrives through a connection; a snapshot without one is not this source's. */
    private static WorkspaceConnectionRef scmIntegration(ItemSnapshot pinned) {
        var integration = pinned.integration();
        if (integration == null)
            throw new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, "The pinned work has no SCM connection");
        return integration;
    }
}
