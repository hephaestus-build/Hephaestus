package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
final class PracticesDataOwner extends OwnedStores implements DataOwner {

    PracticesDataOwner(ObjectMapper mapper, PracticesPersonDataCatalog catalog) {
        super(mapper, catalog);
    }

    @Override
    public Owner owner() {
        return Owner.PRACTICES;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Frozen frozen) return records(frozen);
        // The Mentor supplies the person's delivered feedback. The underlying review records stay in access requests.
        return List.of();
    }
}
