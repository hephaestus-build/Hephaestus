package de.tum.cit.aet.hephaestus.connections;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.connections.connection.IntegrationCoreConnectionPersonDataCatalog;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventPersonDataCatalog;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class ConnectionsDataOwner extends OwnedStores implements DataOwner {

    ConnectionsDataOwner(
            ObjectMapper mapper,
            IntegrationCoreConnectionPersonDataCatalog integrationCoreConnection,
            ProviderEventPersonDataCatalog providerEvent,
            GitHubInstallationPersonDataCatalog gitHubInstallation) {
        super(mapper, integrationCoreConnection, providerEvent, gitHubInstallation);
    }

    @Override
    public Owner owner() {
        return Owner.CONNECTIONS;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Frozen frozen) return records(frozen);
        // Provider events and installation records belong to access requests.
        return List.of();
    }
}
