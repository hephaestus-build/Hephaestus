package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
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
    private final StoredWorkReader stored;
    private final IdentityProviderLookup providers;

    public WorkspaceConnectionRef authorize(long workspaceId, long connectionId, StoredRepository repository) {
        return authorize(workspaceId, connectionId, repository, provider(repository));
    }

    Map<Long, IdentityProviderLookup.Provider> providersFor(Collection<StoredRepository> rows) {
        return providers.requireByIds(
                rows.stream().map(StoredRepository::providerId).collect(Collectors.toSet()));
    }

    IdentityProviderLookup.Provider provider(StoredRepository repository) {
        return providers
                .findById(repository.providerId())
                .orElseThrow(() -> unavailable("Repository provider is unavailable"));
    }

    WorkspaceConnectionRef authorize(
            long workspaceId,
            long connectionId,
            StoredRepository repository,
            IdentityProviderLookup.Provider provider) {
        var connection = connection(workspaceId, connectionId, repository, provider);
        return new WorkspaceConnectionRef(
                connection.kind(), workspaceId, connection.providerAccountId(), connection.connectionId());
    }

    ActiveConnection connection(
            long workspaceId,
            long connectionId,
            StoredRepository repository,
            IdentityProviderLookup.Provider provider) {
        if (provider.id() != repository.providerId()) throw unavailable("Repository provider changed");
        var kind = IntegrationKind.of(provider.type());
        if (kind == null || kind.family() != IntegrationFamily.SCM)
            throw unavailable("Repository does not belong to an SCM provider");
        if (!stored.monitors(workspaceId, connectionId, repository.id(), false))
            throw unavailable("Workspace does not monitor this repository identity");
        var connection = connections
                .findActive(workspaceId, connectionId)
                .filter(source -> source.kind().equals(kind))
                .orElseThrow(() -> unavailable("SCM connection is unavailable"));
        if (!connection.isAt(provider.serverUrl()))
            throw unavailable("Repository belongs to another provider instance");
        return connection;
    }

    StoredRepository claim(long repositoryId) {
        stored.claimForIndex(repositoryId);
        return require(repositoryId);
    }

    StoredRepository require(long repositoryId) {
        return stored.repository(repositoryId).orElseThrow(ScmItemAccess::gone);
    }

    private static ItemCaptureException unavailable(String reason) {
        return new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, reason);
    }
}
