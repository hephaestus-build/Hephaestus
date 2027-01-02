package de.tum.cit.aet.hephaestus.evaluation.runs;

import de.tum.cit.aet.hephaestus.evaluation.cases.CasePersonDataCatalog;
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

    EvaluationDataOwner(
            PersonDataRows operations, CalibrationConversationData conversations, CasePersonDataCatalog cases) {
        local = OwnedStores.of(operations, conversations, cases);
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
        return Owner.EVALUATION;
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Frozen frozen) return local.records(frozen);
        return List.of();
    }
}
