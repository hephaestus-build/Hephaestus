package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class PracticesDataOwner implements DataOwner {
    private final OwnedStores local;

    PracticesDataOwner(PersonDataRows operations, PracticePublicationPersonDataCatalog catalog) {
        local = OwnedStores.of(operations, catalog);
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
        return List.of();
    }
}
