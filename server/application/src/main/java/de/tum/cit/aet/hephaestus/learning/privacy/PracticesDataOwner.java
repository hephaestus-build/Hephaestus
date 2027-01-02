package de.tum.cit.aet.hephaestus.learning.privacy;

import de.tum.cit.aet.hephaestus.learning.adapter.PracticePublicationPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class PracticesDataOwner implements DataOwner {
    private final OwnedStores local;

    PracticesDataOwner(
            PersonDataRows operations,
            PracticePublicationPersonDataCatalog catalog,
            LearningPersonDataCatalog learning) {
        local = OwnedStores.of(operations, catalog, learning);
    }

    @Override
    public Map<String, Step> stores() {
        return local.steps();
    }

    @Override
    public Owner owner() {
        return Owner.PRACTICES;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Frozen frozen) return local.records(frozen);
        return List.of();
    }
}
