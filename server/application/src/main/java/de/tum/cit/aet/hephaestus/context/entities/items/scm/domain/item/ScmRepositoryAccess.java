package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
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

    public Map<Long, IdentityProviderLookup.Provider> providersFor(Collection<StoredRepository> rows) {
        return providers.requireByIds(
                rows.stream().map(StoredRepository::serverId).collect(Collectors.toSet()));
    }

    public IdentityProviderLookup.Provider provider(StoredRepository repository) {
        return providers
                .findById(repository.serverId())
                .orElseThrow(() -> unavailable("Repository provider is unavailable"));
    }

    public WorkspaceConnectionRef authorize(
            long workspaceId,
            long connectionId,
            StoredRepository repository,
            IdentityProviderLookup.Provider provider) {
        var connection = connection(workspaceId, connectionId, repository, provider);
        return new WorkspaceConnectionRef(
                connection.kind(), workspaceId, connection.providerAccountId(), connection.connectionId());
    }

    public ActiveConnection connection(
            long workspaceId,
            long connectionId,
            StoredRepository repository,
            IdentityProviderLookup.Provider provider) {
        if (provider.id() != repository.serverId()) throw unavailable("Repository provider changed");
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

    public StoredRepository claim(long repositoryId) {
        stored.claimForIndex(repositoryId);
        return require(repositoryId);
    }

    public StoredRepository require(long repositoryId) {
        return stored.repository(repositoryId).orElseThrow(ScmItemAccess::gone);
    }

    private static ItemCaptureException unavailable(String reason) {
        return new ItemCaptureException(ItemCaptureCode.ITEM_NOT_VISIBLE, reason);
    }
}
