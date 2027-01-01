package de.tum.cit.aet.hephaestus.operations.privacy;

import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ProductfeedbackPersonDataCatalog;
import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ReportDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
final class InstanceDataOwner implements DataOwner {
    private final OwnedStores local;
    private final ReportDeletion feedback;

    InstanceDataOwner(
            PersonDataRows operations, ProductfeedbackPersonDataCatalog productfeedback, ReportDeletion feedback) {
        local = OwnedStores.of(operations, productfeedback);
        this.feedback = feedback;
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
        return new Done(0);
    }

    @Override
    public Owner owner() {
        return Owner.INSTANCE;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Frozen frozen) return local.records(frozen);
        // Product reports belong to access requests.
        return List.of();
    }
}
