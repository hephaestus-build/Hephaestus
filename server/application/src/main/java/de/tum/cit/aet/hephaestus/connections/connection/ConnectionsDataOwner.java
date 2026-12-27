package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class ConnectionsDataOwner implements DataOwner {
    private final OwnedStores local;

    ConnectionsDataOwner(PersonDataCatalog.ConnectionStores[] catalogs) {
        local = OwnedStores.of(catalogs);
    }

    @Override
    public Map<String, Policy> stores() {
        return local.policies();
    }

    @Override
    public Found find(Search search) {
        return local.find(search);
    }

    @Override
    public Result erase(Removal removal) {
        return local.erase(removal);
    }

    @Override
    public Owner owner() {
        return Owner.CONNECTIONS;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Frozen frozen) return local.records(frozen);
        // Provider events and installation records belong to access requests.
        return List.of();
    }
}
