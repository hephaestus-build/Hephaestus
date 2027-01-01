package de.tum.cit.aet.hephaestus.operations.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ProductfeedbackPersonDataCatalog;
import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ReportDeletion;
import de.tum.cit.aet.hephaestus.operations.research.ResearchDisclosureAccountErasureAdapter;
import de.tum.cit.aet.hephaestus.operations.research.adapter.ResearchDisclosurePersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class InstanceDataOwner implements DataOwner {
    private final OwnedStores local;
    private final ReportDeletion feedback;
    private final ResearchDisclosureAccountErasureAdapter research;

    InstanceDataOwner(
            PersonDataRows operations,
            ProductfeedbackPersonDataCatalog productfeedback,
            ResearchDisclosurePersonDataCatalog researchDisclosure,
            ReportDeletion feedback,
            ResearchDisclosureAccountErasureAdapter research) {
        local = OwnedStores.of(operations, productfeedback, researchDisclosure);
        this.feedback = feedback;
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
        feedback.eraseAccount(account.accountId());
        research.eraseAccount(account.accountId());
        return new Done(0);
    }

    @Override
    public Owner owner() {
        return Owner.INSTANCE;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Frozen frozen) return local.records(frozen);
        // Product reports and research disclosures belong to access requests.
        return List.of();
    }
}
