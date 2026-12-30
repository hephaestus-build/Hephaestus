package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import java.util.Collection;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ScmRepositoryAccess {
    private final ActiveConnections connections;
    private final RepositoryRepository repositories;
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

    Repository require(long repositoryId) {
        return repositories.findById(repositoryId).orElseThrow(ScmItemService::gone);
    }

    private static ItemCaptureException unavailable(String reason) {
        return new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, reason);
    }
}
