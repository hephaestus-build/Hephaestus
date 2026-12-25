package de.tum.cit.aet.hephaestus.agentruns.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class AiDataOwner extends OwnedStores implements DataOwner {

    AiDataOwner(ObjectMapper mapper, AgentPersonDataCatalog catalog) {
        super(mapper, catalog);
    }

    @Override
    public Owner owner() {
        return Owner.AI;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Frozen frozen) return records(frozen);
        // Model calls, job records and transcripts belong to access requests.
        return List.of();
    }
}
