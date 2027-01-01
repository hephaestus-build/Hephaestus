package de.tum.cit.aet.hephaestus.evaluation.studies;

import de.tum.cit.aet.hephaestus.evaluation.studies.adapter.ResearchDisclosurePersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class EvaluationDataOwner implements DataOwner {
    private final OwnedStores local;
    private final ResearchDisclosureAccountErasureAdapter research;

    EvaluationDataOwner(
            PersonDataRows operations,
            ResearchDisclosurePersonDataCatalog researchDisclosure,
            ResearchDisclosureAccountErasureAdapter research) {
        local = OwnedStores.of(operations, researchDisclosure);
        this.research = research;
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
        if (!(removal instanceof EraseReferences account)) return local.erase(removal);
        research.eraseAccount(account.accountId());
        return new Done(0);
    }

    @Override
    public Owner owner() {
        return Owner.EVALUATION;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Frozen frozen) return local.records(frozen);
        // Research disclosures belong to access requests.
        return List.of();
    }
}
