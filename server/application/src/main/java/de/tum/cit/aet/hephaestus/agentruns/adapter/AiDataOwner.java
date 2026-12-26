package de.tum.cit.aet.hephaestus.agentruns.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class AiDataOwner implements DataOwner {
    private final OwnedStores local;

    AiDataOwner(AgentPersonDataCatalog catalog) {
        local = OwnedStores.of(catalog);
    }

    @Override
    public Set<String> stores() {
        return local.names();
    }

    @Override
    public Owner owner() {
        return Owner.AI;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Frozen frozen) return local.records(frozen);
        // Model calls, job records and transcripts belong to access requests.
        return List.of();
    }
}
