package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class ConnectionsDataOwner implements DataOwner {
    private final OwnedStores local;
    private final ConnectionAuditAccountErasureAdapter audit;

    ConnectionsDataOwner(
            PersonDataRows operations,
            PersonDataCatalog.ConnectionStores[] catalogs,
            ConnectionAuditAccountErasureAdapter audit) {
        local = OwnedStores.of(operations, catalogs);
        this.audit = audit;
    }

    @Override
    public Map<String, Step> stores() {
        return local.steps();
    }

    @Override
    public void eraseReferences(long accountId) {
        audit.eraseAccount(accountId);
    }

    @Override
    public Owner owner() {
        return Owner.CONNECTIONS;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Selected selected) return local.records(selected);
        // Provider events and installation records belong to access requests.
        return List.of();
    }
}
