package de.tum.cit.aet.hephaestus.operations.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Done;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.EraseReferences;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FeedbackAccountErasureAdapter;
import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ProductfeedbackPersonDataCatalog;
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
    private final FeedbackAccountErasureAdapter feedback;
    private final ResearchDisclosureAccountErasureAdapter research;

    InstanceDataOwner(
            ProductfeedbackPersonDataCatalog productfeedback,
            ResearchDisclosurePersonDataCatalog researchDisclosure,
            FeedbackAccountErasureAdapter feedback,
            ResearchDisclosureAccountErasureAdapter research) {
        local = OwnedStores.of(productfeedback, researchDisclosure);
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
