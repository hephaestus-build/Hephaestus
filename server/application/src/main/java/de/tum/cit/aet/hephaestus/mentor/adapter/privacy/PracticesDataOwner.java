package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class PracticesDataOwner implements DataOwner {
    private final OwnedStores local;

    PracticesDataOwner(PracticesPersonDataCatalog catalog, PersonDataCatalog.PracticeStores publications) {
        local = OwnedStores.of(catalog, publications);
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
        return Owner.PRACTICES;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Frozen frozen) return local.records(frozen);
        // The Mentor supplies the person's delivered feedback. The underlying review records stay in access requests.
        return List.of();
    }
}
