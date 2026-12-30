package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.integrations.GitCredential;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCloneUrl;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryFetchException;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@RequiredArgsConstructor
public class ScmRepositoryAccess {
    private final ActiveConnections connections;
    private final ScmItemAccess items;
    private final RepositoryRepository repositories;
    private final GitCredentials credentials;
    private final GitRepositoryManager git;
    private final IdentityProviderLookup providers;

    public WorkspaceConnectionRef authorize(long workspaceId, long connectionId, Repository repository) {
        return authorize(workspaceId, connectionId, repository, provider(repository));
    }

    Map<Long, IdentityProviderLookup.Provider> providersFor(Collection<Repository> rows) {
        return providers.requireByIds(
                rows.stream().map(Repository::getProviderId).collect(Collectors.toSet()));
    }

    IdentityProviderLookup.Provider provider(Repository repository) {
        return providers
                .findById(repository.getProviderId())
                .orElseThrow(() -> unavailable("Repository provider is unavailable"));
    }

    WorkspaceConnectionRef authorize(
            long workspaceId, long connectionId, Repository repository, IdentityProviderLookup.Provider provider) {
        var connection = connection(workspaceId, connectionId, repository, provider);
        return new WorkspaceConnectionRef(
                connection.kind(), workspaceId, connection.providerAccountId(), connection.connectionId());
    }

    private ActiveConnection connection(
            long workspaceId, long connectionId, Repository repository, IdentityProviderLookup.Provider provider) {
        if (provider.id() != repository.getProviderId()) throw unavailable("Repository provider changed");
        var kind = IntegrationKind.of(provider.type());
        if (kind == null || kind.family() != IntegrationFamily.SCM)
            throw unavailable("Repository does not belong to an SCM provider");
        if (!repositories.monitors(workspaceId, connectionId, repository.getId()))
            throw unavailable("Workspace does not monitor this repository identity");
        var connection = connections
                .findActive(workspaceId, connectionId)
                .filter(source -> source.kind().equals(kind))
                .orElseThrow(() -> unavailable("SCM connection is unavailable"));
        if (!connection.isAt(provider.serverUrl()))
            throw unavailable("Repository belongs to another provider instance");
        return connection;
    }

    /** A mirror that an authorized workspace reads: its key, its clone URL and the provider it is fetched from. */
    public record Remote(RepositoryKey key, String cloneUrl, IntegrationKind kind, long connectionId) {}

    /** Whether an item of {@code kind} reads a repository mirror: a repository or a file does, work does not. */
    public static boolean readsMirror(ItemKind kind) {
        return kind.equals(ScmItemEvents.REPOSITORY) || kind.equals(ScmItemEvents.FILE);
    }

    Repository require(long repositoryId) {
        return repositories.findById(repositoryId).orElseThrow(ScmItemService::gone);
    }

    /** The mirror that a repository or a file item reads, behind the item checks that its pin makes first. */
    public Remote remote(ItemRef item) {
        if (!readsMirror(item.kind())) throw new IllegalArgumentException("Work reads no repository mirror");
        boolean file = item.kind().equals(ScmItemEvents.FILE);
        items.require(item);
        if (file ? item.path() == null : item.sourceId() == null) throw ScmItemAccess.invisible();
        ItemRef holder = file ? items.parent(item, ScmItemEvents.REPOSITORY) : item;
        Repository repository = require(Objects.requireNonNull(holder.sourceId()));
        return remote(item.workspaceId(), ScmItemAccess.connectionId(item), repository);
    }

    /** The mirror of {@code repository} behind the same checks as {@link #authorize}; reads only the database. */
    public Remote remote(long workspaceId, long connectionId, Repository repository) {
        var connection = connection(workspaceId, connectionId, repository, provider(repository));
        if (!git.isEnabled())
            throw new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "Git capture is disabled");
        String clone = GitCloneUrl.of(connection.serverUrl(), repository.getNameWithOwner())
                .orElseThrow(() -> unavailable("Repository path is invalid"));
        return new Remote(new RepositoryKey(workspaceId, repository.getId()), clone, connection.kind(), connectionId);
    }

    /** Whether the mirror was fetched and holds the commit that {@code version} of a repository or a file reads. */
    boolean holds(Remote remote, ItemRef item, ItemVersion version) {
        String sha = item.kind().equals(ScmItemEvents.FILE) ? version.baseVersion() : version.value();
        return sha != null && git.isRepositoryCloned(remote.key()) && git.commitExists(remote.key(), sha);
    }

    /**
     * Mints the credential and fetches the mirror. Neither call has a time bound, so a transaction that waited on them
     * would hold its connection and row locks for as long as the provider takes.
     */
    public RepositoryKey sync(Remote remote) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A repository mirror syncs only outside a database transaction");
        var key = remote.key();
        GitCredential credential;
        try {
            credential = credentials
                    .find(key.workspaceId(), remote.connectionId(), remote.kind(), remote.cloneUrl())
                    .orElseThrow(() -> new ItemCaptureException(
                            ItemCaptureCode.SOURCE_NOT_READY, "SCM credentials are unavailable"));
        } catch (RepositoryFetchException e) {
            throw new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "The SCM gave no access token now", e);
        }
        try {
            git.ensureRepository(key, remote.cloneUrl(), credential);
        } catch (RepositoryFetchException e) {
            // The token can be a cached one that the provider refuses since it suspended the access: the reader waits.
            if (connections
                    .findActive(key.workspaceId(), remote.connectionId())
                    .filter(source -> source.has(ConnectionProblemType.PROVIDER_SUSPENDED))
                    .isPresent())
                throw new ItemCaptureException(
                        ItemCaptureCode.SOURCE_NOT_READY, "The provider suspends access to the repository", e);
            throw e;
        }
        return key;
    }

    private static ItemCaptureException unavailable(String reason) {
        return new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, reason);
    }
}
