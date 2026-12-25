package de.tum.cit.aet.hephaestus.operations;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ProductfeedbackPersonDataCatalog;
import de.tum.cit.aet.hephaestus.operations.research.adapter.ResearchDisclosurePersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class InstanceDataOwner extends OwnedStores implements DataOwner {

    InstanceDataOwner(
            ObjectMapper mapper,
            ProductfeedbackPersonDataCatalog productfeedback,
            ResearchDisclosurePersonDataCatalog researchDisclosure) {
        super(mapper, productfeedback, researchDisclosure);
    }

    @Override
    public Owner owner() {
        return Owner.INSTANCE;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Frozen frozen) return records(frozen);
        // Product reports and research disclosures belong to access requests.
        return List.of();
    }
}
