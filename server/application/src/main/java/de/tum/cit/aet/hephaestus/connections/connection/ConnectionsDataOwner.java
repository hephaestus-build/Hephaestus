package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class ConnectionsDataOwner extends OwnedStores implements DataOwner {

    ConnectionsDataOwner(PersonDataCatalog.ConnectionStores[] catalogs) {
        super(catalogs);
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
