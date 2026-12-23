package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCloneUrl;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.scm.spi.ScmTokenSource;
import de.tum.cit.aet.hephaestus.work.scm.spi.ScmTokenUnavailableException;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@RequiredArgsConstructor
public class ScmRepositoryAccess {
    private final SourceConnections connections;
    private final ScmItemAccess items;
    private final RepositoryRepository repositories;
    private final List<ScmTokenSource> tokens;
    private final GitRepositoryManager git;
    private final IdentityProviderLookup providers;

    public WorkspaceConnectionRef authorize(long workspaceId, Repository repository) {
        return authorize(workspaceId, repository, provider(repository));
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
            long workspaceId, Repository repository, IdentityProviderLookup.Provider provider) {
        if (provider.id() != repository.getProviderId()) throw unavailable("Repository provider changed");
        var kind = provider.kind();
        if (kind != IntegrationKind.GITHUB && kind != IntegrationKind.GITLAB)
            throw unavailable("Repository does not belong to an SCM provider");
        if (!repositories.isMonitored(workspaceId, repository.getId()))
            throw unavailable("Workspace does not monitor this repository identity");
        var connection = connections
                .findActive(workspaceId, kind)
                .orElseThrow(() -> unavailable("SCM connection is unavailable"));
        if (!connection.isAt(provider.serverUrl()))
            throw unavailable("Repository belongs to another provider instance");
        return new WorkspaceConnectionRef(kind, workspaceId, connection.providerAccountId(), connection.connectionId());
    }

    /** A mirror that an authorized workspace reads: its key, its clone URL and the credentials that fetch it. */
    public record Remote(RepositoryKey key, String cloneUrl, ScmTokenSource source) {}

    /** Whether an item of {@code kind} reads a repository mirror: a repository or a file does, work does not. */
    public static boolean readsMirror(ItemKind kind) {
        return kind.equals(ScmItemEvents.REPOSITORY) || kind.equals(ScmItemEvents.FILE);
    }

    /** The mirror that a repository or a file item reads, behind the item checks that its pin makes first. */
    public Remote remote(ItemRef item) {
        if (!readsMirror(item.kind())) throw new IllegalArgumentException("Work reads no repository mirror");
        boolean file = item.kind().equals(ScmItemEvents.FILE);
        items.require(item);
        if (file ? item.path() == null : item.sourceId() == null) throw ScmItemService.invisible();
        ItemRef holder = file ? items.parent(item, ScmItemEvents.REPOSITORY) : item;
        Repository repository =
                repositories.findById(Objects.requireNonNull(holder.sourceId())).orElseThrow(ScmItemService::gone);
        return remote(item.workspaceId(), repository);
    }

    /** The mirror of {@code repository} behind the same checks as {@link #authorize}; reads only the database. */
    public Remote remote(long workspaceId, Repository repository) {
        var provider = provider(repository);
        var integration = authorize(workspaceId, repository, provider);
        if (!git.isEnabled())
            throw new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "Git capture is disabled");
        var sources =
                tokens.stream().filter(s -> s.kind() == integration.kind()).toList();
        if (sources.size() != 1)
            throw new ItemCaptureException(
                    ItemCaptureCode.SOURCE_NOT_READY, "SCM credentials are unavailable or ambiguous");
        var source = sources.getFirst();
        String origin = source.serverUrl(workspaceId).orElseThrow(() -> unavailable("SCM origin is unavailable"));
        if (!ScmOrigin.of(origin).equals(ScmOrigin.of(provider.serverUrl())))
            throw unavailable("SCM credential origin changed");
        String clone = GitCloneUrl.of(origin, repository.getNameWithOwner())
                .orElseThrow(() -> unavailable("Repository path is invalid"));
        return new Remote(new RepositoryKey(workspaceId, repository.getId()), clone, source);
    }

    /**
     * Mints the credential and fetches the mirror. Neither call has a time bound, so a transaction that waited on them
     * would hold its connection and row locks for as long as the provider takes.
     */
    public RepositoryKey sync(Remote remote) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A repository mirror syncs only outside a database transaction");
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
        return key;
    }

    private static ItemCaptureException unavailable(String reason) {
        return new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, reason);
    }
}
