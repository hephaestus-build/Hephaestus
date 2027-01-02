package de.tum.cit.aet.hephaestus.learning.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class LearningDataOwner implements DataOwner {
    private final OwnedStores local;

    LearningDataOwner(PersonDataRows operations, LearningPersonDataCatalog learning) {
        local = OwnedStores.of(operations, learning);
    }

    @Override
    public Map<String, Step> stores() {
        return local.steps();
    }

    @Override
    public Owner owner() {
        return Owner.LEARNING;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Selected selected) return local.records(selected);
        return List.of();
    }
}
